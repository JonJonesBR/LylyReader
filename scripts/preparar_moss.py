"""Gera grafos sem pesos e o mapa de conversão do MOSS (Python + onnx).

Uso: python scripts/preparar_moss.py DIRETORIO. Arquivos de entrada no Hugging Face:
marcosremar2/moss-nano-ptbr-4voices @ 6e9a04bed84c8f061b7d345303dc2994322abc3e
(pytorch_model.bin) e OpenMOSS-Team/MOSS-TTS-Nano-100M-ONNX @
1a901c370ea95b087bb36ed0b6e227c51c9801ef (manifest e os três .onnx abaixo).
A conversão de BF16 para INT8 por canal ocorre no aparelho ao instalar o pacote.
"""
import collections
import hashlib
import io
import json
import pickle
import struct
import sys
import zipfile
from pathlib import Path

import onnx
from onnx import TensorProto, helper

ROOT = Path(__file__).resolve().parents[1] / 'app/src/main'
OUT = ROOT / 'assets/moss'
SRC = Path(sys.argv[1])
BIN = SRC / 'pytorch_model.bin'


class Metadata(pickle.Unpickler):
    """Só lê descritores. Não importa torch nem executa código do modelo."""

    def find_class(self, module, name):
        return {
            ('torch', 'BFloat16Storage'): 'bf16',
            ('collections', 'OrderedDict'): collections.OrderedDict,
            ('torch._utils', '_rebuild_tensor_v2'): self.tensor,
        }[module, name]

    def persistent_load(self, key):
        assert key[1] == 'bf16'
        return key[2]

    @staticmethod
    def tensor(storage, start, dims, strides, *_):
        assert start == 0 and strides[-1] == 1
        assert len(dims) == 1 or strides[0] == dims[1]
        return storage, dims


def checkpoint():
    with BIN.open('rb') as raw, zipfile.ZipFile(BIN) as archive:
        assert hashlib.file_digest(raw, 'sha256').hexdigest() == (
            'ffe0e9cfe61741beb1c305471092980cb853bd9bd6e02151d30ae63234a418ae')
        folder = archive.namelist()[0].split('/')[0]
        state = Metadata(io.BytesIO(archive.read(folder + '/data.pkl'))).load()
        for name, (storage, dims) in state.items():
            entry = archive.getinfo(folder + '/data/' + storage)
            assert entry.compress_type == zipfile.ZIP_STORED
            raw.seek(entry.header_offset + 26)
            offset = entry.header_offset + 30 + sum(struct.unpack('<HH', raw.read(4)))
            yield name, (offset, dims)


def matrices(local):
    # As matrizes lineares foram transpostas e renomeadas pelo exportador ONNX.
    prefix = 'local_transformer' if local else 'transformer'
    for layer in range(1 if local else 12):
        for block in ('attn.c_attn', 'attn.c_proj', 'mlp.fc_in', 'mlp.fc_out'):
            yield f'{prefix}.h.{layer}.{block}.weight'
    if local:
        yield 'text_lm_head.weight'
        for i in range(16):
            yield f'audio_lm_heads.{i}.weight'


class Layout:
    def __init__(self):
        self.state = dict(checkpoint())
        self.entries = {}
        self.size = 0

    def bind(self, tensor, name, quantize):
        source, dims = self.state[name]
        rows, cols = dims if len(dims) == 2 else (1, dims[0])
        assert tuple(tensor.dims) == (dims[::-1] if quantize else dims), name
        size = rows * cols * (1 if quantize else 4)
        if name not in self.entries:
            self.entries[name] = (self.size, source, rows, cols, int(quantize))
            self.size += size + (rows * 4 if quantize else 0)
        pos = self.entries[name][0]
        external(tensor, pos, size)
        if quantize:
            tensor.data_type = TensorProto.INT8
            scale = TensorProto(name=tensor.name + '_scale', data_type=TensorProto.FLOAT, dims=[rows])
            external(scale, pos + size, rows * 4)
            return scale

    def save(self):
        assert set(self.state) == set(self.entries), set(self.state) - set(self.entries)
        with (OUT / 'layout.txt').open('w') as out:
            for _, source, rows, cols, q in self.entries.values():
                print(source, rows, cols, q, file=out)
        print('weights.data:', self.size)


def external(tensor, offset, size):
    tensor.ClearField('external_data')
    tensor.data_location = TensorProto.EXTERNAL
    for key, value in dict(location='weights.data', offset=offset, length=size).items():
        tensor.external_data.add(key=key, value=str(value))


def graph(layout, filename):
    model = onnx.load(SRC / f'moss_tts_{filename}.onnx', load_external_data=False)
    model.opset_import.append(helper.make_opsetid('com.microsoft', 1))
    g = model.graph
    names = matrices(filename.startswith('local'))
    scales = {}
    for tensor in list(g.initializer):
        if tensor.name.startswith('onnx::MatMul'):
            scale = layout.bind(tensor, next(names), True)
            scales[tensor.name] = scale.name
            g.initializer.append(scale)
        else:
            layout.bind(tensor, tensor.name.split('model.')[1], False)
    assert next(names, None) is None
    nodes = list(g.node)
    del g.node[:]
    aliases = {}
    for n in nodes:
        if n.op_type == 'Identity' and n.input[0] in scales:
            aliases[n.output[0]] = n.input[0]
            continue
        if n.op_type == 'Identity' and n.output[0].endswith('.weight'):
            # O modelo base compartilha LayerNorms idênticas. O ajuste pode divergir.
            t = g.initializer.add(name=n.output[0], data_type=TensorProto.FLOAT, dims=[768])
            layout.bind(t, t.name.split('model.')[1], False)
            continue
        if n.op_type == 'MatMul':
            weight = aliases.get(n.input[1], n.input[1])
            if weight in scales:
                n.input[1] = weight
                n.input.append(scales[weight])
                n.op_type, n.domain = 'DynamicQuantizeMatMul', 'com.microsoft'
        g.node.append(n)
    onnx.save(model, OUT / (filename + '.onnx'))


def prompts():
    m = json.loads((SRC / 'browser_poc_manifest.json').read_text())
    p = m['prompt_templates']
    with (OUT / 'prompts.txt').open('w') as out:
        for key in ('user_prompt_prefix', 'user_prompt_after_reference', 'assistant_prompt_prefix'):
            print(*p[key + '_token_ids'], file=out)
        for name in ('Ava', 'Adam'):
            ref = next(v for v in m['builtin_voices'] if v['voice'] == name)
            print(*(x for row in ref['prompt_audio_codes'] for x in row), file=out)


if __name__ == '__main__':
    OUT.mkdir(exist_ok=True)
    layout = Layout()
    for file in ('prefill', 'decode_step', 'local_fixed_sampled_frame'):
        graph(layout, file)
    layout.save()
    prompts()
