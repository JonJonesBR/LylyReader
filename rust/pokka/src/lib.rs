//! Ponte em C entre o app (JNA) e o motor Pokka, que é o crate `pokka-core`, em Rust puro, na CPU.
//!
//! Um `Motor` é um modelo carregado. As chamadas bloqueiam e valem para uma thread por vez. Erro volta como nulo ou 0,
//! com o motivo em `pokka_erro`. Nenhum pânico do Rust atravessa a fronteira.

mod acabamento;

use std::cell::RefCell;
use std::ffi::{c_char, CStr, CString};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::{ptr, slice};

use pokka_core::{
    chunking, default_chunk_max_steps, filter_silence_stop, short_chunk_silence_samples,
    ChunkAccumulator, GenParams, PokkaFrontend, Runtime, SilenceStopMonitor, DEFAULT_FADE_SAMPLES,
    DEFAULT_MAX_PAUSE_SAMPLES,
};

/// Valores por quadro da voz. Cada quadro representa 80 ms da gravação de onde a voz saiu.
const VALORES_POR_QUADRO: usize = 32;
/// Os mesmos valores do `generate` oficial.
const TEMPERATURA: f32 = 0.25;
const QUADROS_POR_ENTREGA: usize = 8;
const MINIMO_DE_TOKENS_POR_TRECHO: usize = 25;

pub struct Motor {
    modelo: Runtime,
    texto: PokkaFrontend,
    audio: Vec<f32>,
}

thread_local! {
    static ERRO: RefCell<CString> = RefCell::new(CString::default());
}

fn guardar_erro(mensagem: String) {
    let limpa = mensagem.replace('\0', " ");
    ERRO.with(|e| *e.borrow_mut() = CString::new(limpa).unwrap_or_default());
}

/// Executa `f`; erro ou pânico vira `em_falha`, com a mensagem guardada para `pokka_erro`.
fn protegido<R>(em_falha: R, f: impl FnOnce() -> Result<R, String>) -> R {
    let mensagem = match catch_unwind(AssertUnwindSafe(f)) {
        Ok(Ok(valor)) => return valor,
        Ok(Err(mensagem)) => mensagem,
        Err(panico) => panico
            .downcast_ref::<String>()
            .cloned()
            .or_else(|| panico.downcast_ref::<&str>().map(|s| s.to_string()))
            .unwrap_or_else(|| "falha interna do Pokka".to_string()),
    };
    guardar_erro(mensagem);
    em_falha
}

/// # Safety
/// `texto` é nulo ou aponta para uma string terminada em zero.
unsafe fn ler<'a>(texto: *const c_char, nome: &str) -> Result<&'a str, String> {
    if texto.is_null() {
        return Err(format!("{nome} ausente"));
    }
    unsafe { CStr::from_ptr(texto) }.to_str().map_err(|_| format!("{nome} não está em UTF-8"))
}

/// Motivo do último erro nesta thread. Vale até a próxima chamada que falhar.
#[no_mangle]
pub extern "C" fn pokka_erro() -> *const c_char {
    ERRO.with(|e| e.borrow().as_ptr())
}

/// Carrega o pacote da pasta. Nulo em caso de erro. `RAYON_NUM_THREADS`, lida na primeira fala, define as threads.
///
/// # Safety
/// `pasta` aponta para uma string terminada em zero.
#[no_mangle]
pub unsafe extern "C" fn pokka_abrir(pasta: *const c_char) -> *mut Motor {
    protegido(ptr::null_mut(), || {
        let pasta = unsafe { ler(pasta, "pasta") }?;
        let modelo = Runtime::new(pasta, true, "cpu")?;
        let texto = PokkaFrontend::from_bundle_dir(pasta)?;
        Ok(Box::into_raw(Box::new(Motor { modelo, texto, audio: Vec::new() })))
    })
}

/// # Safety
/// `motor` veio de `pokka_abrir` e não é usado depois daqui.
#[no_mangle]
pub unsafe extern "C" fn pokka_fechar(motor: *mut Motor) {
    if !motor.is_null() {
        protegido((), || {
            drop(unsafe { Box::from_raw(motor) });
            Ok(())
        });
    }
}

/// Fala `texto` e guarda o áudio (24 kHz, mono) para `pokka_audio`. Devolve 1, ou 0 em caso de erro.
///
/// `variedade` (ex.: "pt-BR") pode ser nula. `voz` tem `valores` números, 32 por quadro.
///
/// # Safety
/// `motor` veio de `pokka_abrir`; os textos terminam em zero; `voz` tem `valores` números.
#[no_mangle]
pub unsafe extern "C" fn pokka_falar(
    motor: *mut Motor,
    texto: *const c_char,
    idioma: *const c_char,
    variedade: *const c_char,
    voz: *const f32,
    valores: usize,
    semente: u64,
) -> u8 {
    protegido(0, || {
        let motor = unsafe { motor.as_mut() }.ok_or("motor fechado")?;
        let texto = unsafe { ler(texto, "texto") }?;
        let idioma = unsafe { ler(idioma, "idioma") }?;
        let variedade =
            if variedade.is_null() { None } else { Some(unsafe { ler(variedade, "variedade") }?) };
        if voz.is_null() || valores == 0 || valores % VALORES_POR_QUADRO != 0 {
            return Err("voz inválida".to_string());
        }
        let voz = unsafe { slice::from_raw_parts(voz, valores) };
        motor.audio = Vec::new();
        motor.audio = falar(motor, texto, idioma, variedade, voz, semente)?;
        Ok(1)
    })
}

/// Áudio da última fala, em `quantidade` amostras. Vale até a próxima fala ou até fechar o motor.
///
/// # Safety
/// `motor` veio de `pokka_abrir`; `quantidade` aponta para um inteiro.
#[no_mangle]
pub unsafe extern "C" fn pokka_audio(motor: *const Motor, quantidade: *mut usize) -> *const f32 {
    let audio = unsafe { motor.as_ref() }.map_or(&[][..], |m| &m.audio);
    if let Some(q) = unsafe { quantidade.as_mut() } {
        *q = audio.len();
    }
    audio.as_ptr()
}

/// Libera o buffer do último áudio para devolver a memória logo após copiar/gravar.
///
/// # Safety
/// `motor` veio de `pokka_abrir`.
#[no_mangle]
pub unsafe extern "C" fn pokka_liberar_audio(motor: *mut Motor) {
    if let Some(m) = unsafe { motor.as_mut() } {
        std::mem::take(&mut m.audio);
    }
}

/// O mesmo caminho do `generate` oficial: parte o texto, fala cada trecho e junta com as pausas do motor.
fn falar(
    motor: &Motor,
    texto: &str,
    idioma: &str,
    variedade: Option<&str>,
    voz: &[f32],
    semente: u64,
) -> Result<Vec<f32>, String> {
    let variedade = variedade.or((idioma == "en").then_some("en-US"));
    let codificar = |trecho: &str| motor.texto.encode(idioma, trecho, variedade);
    let trechos = chunking::split_chunks(
        texto,
        chunking::default_max_tokens(idioma),
        true,
        MINIMO_DE_TOKENS_POR_TRECHO,
        false,
        |trecho| Ok::<usize, String>(codificar(trecho).len()),
    )?;
    let total = trechos.len();
    let mut saida = ChunkAccumulator::new(DEFAULT_FADE_SAMPLES, Some(DEFAULT_MAX_PAUSE_SAMPLES));
    for (i, trecho) in trechos.iter().enumerate() {
        let tokens = codificar(&trecho.text);
        let parametros = GenParams {
            temp: TEMPERATURA,
            max_steps: default_chunk_max_steps(tokens.len()),
            chunk_frames: QUADROS_POR_ENTREGA,
            seed: semente + i as u64,
            ..GenParams::default()
        };
        // Trecho curto: para no silêncio do fim, em vez de seguir até o limite de passos.
        let mut silencio =
            short_chunk_silence_samples(&trecho.text, tokens.len()).map(SilenceStopMonitor::new);
        let mut bruto = Vec::new();
        motor.modelo.stream(&tokens, voz, &parametros, |pcm| {
            let (aproveitar, seguir) = filter_silence_stop(&mut silencio, pcm);
            bruto.extend_from_slice(aproveitar);
            seguir
        })?;
        saida.push_chunk(&bruto, None, &[], trecho.paragraph_end, i + 1 == total);
    }
    acabamento::acabar(&mut saida.pcm);
    Ok(saida.pcm)
}
