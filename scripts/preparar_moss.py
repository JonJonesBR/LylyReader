"""Gera grafos sem pesos e o mapa de conversão do MOSS (Python + onnx).

Uso: python scripts/preparar_moss.py DIRETORIO. Arquivos de entrada no Hugging Face:
marcosremar2/moss-nano-ptbr-4voices @ 6e9a04bed84c8f061b7d345303dc2994322abc3e
(pytorch_model.bin) e OpenMOSS-Team/MOSS-TTS-Nano-100M-ONNX @
1a901c370ea95b087bb36ed0b6e227c51c9801ef (manifest e os três .onnx abaixo).
OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX @ ceff0d0749bfb3fa2d61149794ec6feef0d1e1ae
(moss_audio_tokenizer_decode_step.onnx).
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


# As reescritas dependem da topologia exata desses exports, inclusive da ordem
# dos dois logits de controle (9 para continuar, 7 para encerrar).
GRAFOS = {
    'prefill': 'd56126dcd0574c2f15d98fc6b35eda68d0386b5bd9c5e38e28548d6f2ea8f3db',
    'decode_step': '698cbc2fc1c2feca16e5895614ed52bbb32ded10f236c076f477b2e69abf32d8',
    'local_fixed_sampled_frame': '40cdb00efc171c450cf91468e01429caa41b0252222cd308e978f58fe354afa8',
}


def _otimizar_cache(g, nodes, producers, decode):
    """Guarda K e V por cabeça. Transpõe só o quadro novo ao avançar."""
    assert len(g.output) == 25
    for output in list(g.output)[1:]:
        cast = producers[output.name]
        assert cast.op_type == 'Cast'
        if not decode:
            cast.CopyFrom(helper.make_node(
                'Transpose', cast.input, [output.name], perm=[0, 2, 1, 3]))
            continue
        concat = producers[cast.input[0]]
        assert concat.op_type == 'Concat' and len(concat.input) == 2
        past = output.name.replace('present_', 'past_')
        assert producers[producers[concat.input[0]].input[0]].input[0] == past
        current = concat.input[1]
        heads = current + '_heads'
        nodes.insert(nodes.index(concat), helper.make_node(
            'Transpose', [current], [heads], perm=[0, 2, 1, 3]))
        concat.CopyFrom(helper.make_node('Concat', [past, heads], [output.name], axis=2))
        cast.output[0] += '_unused'

    if decode:
        # O mapa de produtores ainda identifica os caminhos originais por nome.
        for node in nodes:
            if node.op_type != 'MatMul':
                continue
            transpose = producers[node.input[1]]
            concat = producers[transpose.input[0]]
            assert transpose.op_type == 'Transpose' and concat.op_type == 'Concat'
            node.input[1] = concat.output[0]
            if concat.output[0].startswith('present_key_'):
                node.CopyFrom(helper.make_node('FusedMatMul', node.input, node.output,
                                               domain='com.microsoft', transB=1))


def _otimizar_local(g, nodes):
    """Seleciona as duas colunas constantes antes de projetar os 16.384 logits."""
    head = next(n for n in nodes if n.name == '/text_lm_head/MatMul')
    concat = next(n for n in nodes if n.name == '/Concat_16')
    assert head.op_type == 'DynamicQuantizeMatMul' and len(concat.input) == 2
    indices = 'indices_controle'
    g.initializer.append(helper.make_tensor(indices, TensorProto.INT64, [2], [9, 7]))
    for index, axis in ((1, 1), (2, 0)):
        selected = f'controle_{index}'
        nodes.insert(nodes.index(head), helper.make_node(
            'Gather', [head.input[index], indices], [selected], axis=axis))
        head.input[index] = selected
    # Expõe a probabilidade de fim para confirmar silêncio sem mudar o sorteio.
    softmax = next(n for n in nodes if n.name == '/Softmax_1')
    assert softmax.input[0] == concat.output[0]
    g.output.append(helper.make_tensor_value_info(softmax.output[0], TensorProto.FLOAT, [1, 2]))
    head.output[0] = concat.output[0]
    concat.output[0] += '_unused'


def otimizar(model, filename):
    g = model.graph
    decode = filename == 'decode_step'
    for value in list(g.input) + list(g.output):
        dims = value.type.tensor_type.shape.dim
        dims[0].dim_value = 1
        if decode and len(dims) == 3:
            dims[1].dim_value = 1
        if len(dims) == 4:
            assert dims[2].dim_value == 12 and dims[1].dim_param
            dims[2].dim_param = dims[1].dim_param
            dims[1].dim_value = 12
            dims[3].dim_value = 64

    nodes = list(g.node)
    producers = {name: n for n in nodes for name in n.output}
    if filename == 'local_fixed_sampled_frame':
        _otimizar_local(g, nodes)
    else:
        _otimizar_cache(g, nodes, producers, decode)

    # Um único passo, sem padding nem futuro. Todas as posições do histórico
    # são válidas. Preserva as máscaras de amostragem TopK e a causal do prefill.
    if filename != 'prefill':
        for n in nodes:
            if n.op_type == 'Softmax':
                mask = producers[n.input[0]]
                if mask.op_type == 'Where' and mask.input[2].startswith('/Mul'):
                    n.input[0] = mask.input[2]

    # Retira só os caminhos sem consumidores e verifica as dependências.
    needed = {value.name for value in g.output}
    kept = []
    for n in reversed(nodes):
        if needed.intersection(n.output):
            needed.difference_update(n.output)
            needed.update(n.input)
            kept.append(n)
    assert needed <= {v.name for v in [*g.input, *g.initializer]} | {''}
    del g.node[:]
    g.node.extend(reversed(kept))


def decoder():
    """Mantém só as posições válidas no cache do codec, começando com comprimento zero."""
    path = SRC / 'moss_audio_tokenizer_decode_step.onnx'
    assert hashlib.sha256(path.read_bytes()).hexdigest() == (
        '9527c86a29e1837edec1f74db57d5eeaadb3a715af3382703566460afed25855')
    model = onnx.load(path, load_external_data=False)
    model.doc_string += '\nLylyReader: comprimento dinâmico do histórico de atenção.'
    g = model.graph
    assert len(g.input) == len(g.output) == 54
    for value in g.input:
        if 'cached' in value.name:
            axis = -1 if 'positions' in value.name else -2
            value.type.tensor_type.shape.dim[axis].dim_param = 'past_' + value.name.split('_')[-1]
    onnx.save(model, OUT / 'stream.onnx')


def graph(layout, filename):
    path = SRC / f'moss_tts_{filename}.onnx'
    assert hashlib.sha256(path.read_bytes()).hexdigest() == GRAFOS[filename]
    model = onnx.load(path, load_external_data=False)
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
    otimizar(model, filename)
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
    decoder()
    layout.save()
    prompts()
