//! Acabamento de uma fala: volume parecido com o das outras e pouco silêncio nas bordas.
//!
//! O modelo copia o volume da gravação de onde a voz saiu, e as vozes diferem em até 8 dB. Segue o mesmo alvo do
//! acabamento do ZONOS3-Mini (app/src/main/cpp/zonos/zonos_acabamento.cpp).

const TAXA: usize = 24_000;
const ALVO_LUFS: f64 = -20.0;
const GANHO_MAXIMO_DB: f64 = 10.0;
/// O que se corrige da diferença até o alvo. O resto fica, porque parte dela é expressão.
const CORRECAO: f64 = 0.8;
/// Em relação à parte mais forte da fala.
const SILENCIO_DB: f64 = -38.0;
const MARGEM_INICIO: usize = TAXA * 8 / 100;
const MARGEM_FIM: usize = TAXA * 15 / 100;
const RAMPA: usize = TAXA / 100;
const JANELA: usize = TAXA / 100;
/// Acima disto os picos são arredondados, para o ganho não cortar a onda.
const JOELHO: f32 = 0.8;

struct Filtro {
    b: [f64; 3],
    a: [f64; 2],
    z: [f64; 2],
}

impl Filtro {
    fn passar(&mut self, x: f64) -> f64 {
        let y = self.b[0] * x + self.z[0];
        self.z[0] = self.b[1] * x - self.a[0] * y + self.z[1];
        self.z[1] = self.b[2] * x - self.a[1] * y;
        y
    }
}

fn tangente(frequencia: f64) -> f64 {
    (std::f64::consts::PI * frequencia / TAXA as f64).tan()
}

/// Primeiro filtro da norma ITU-R BS.1770: realce dos agudos (a cabeça).
fn realce() -> Filtro {
    let (k, q) = (tangente(1681.974450955533), 0.7071752369554196);
    let vh = 10f64.powf(3.999843853973347 / 20.0);
    let vb = vh.powf(0.4996667741545416);
    let a0 = 1.0 + k / q + k * k;
    Filtro {
        b: [(vh + vb * k / q + k * k) / a0, 2.0 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0],
        a: [2.0 * (k * k - 1.0) / a0, (1.0 - k / q + k * k) / a0],
        z: [0.0; 2],
    }
}

/// Segundo filtro da norma: corte dos graves.
fn corte() -> Filtro {
    let (k, q) = (tangente(38.13547087602444), 0.5003270373238773);
    let a0 = 1.0 + k / q + k * k;
    Filtro {
        b: [1.0, -2.0, 1.0],
        a: [2.0 * (k * k - 1.0) / a0, (1.0 - k / q + k * k) / a0],
        z: [0.0; 2],
    }
}

fn lufs(energia: f64) -> f64 {
    -0.691 + 10.0 * energia.log10()
}

/// Média das energias acima de `piso`, em LUFS. Nenhum se não há.
fn media_acima(energias: &[f64], piso: f64) -> Option<f64> {
    let altas: Vec<f64> = energias.iter().copied().filter(|&e| e > 0.0 && lufs(e) > piso).collect();
    (!altas.is_empty()).then(|| altas.iter().sum::<f64>() / altas.len() as f64)
}

/// Volume percebido, em LUFS, contando só os trechos em que há som. Nenhum se não há som.
fn volume(audio: &[f32]) -> Option<f64> {
    let (mut primeiro, mut segundo) = (realce(), corte());
    let energias: Vec<f64> =
        audio.iter().map(|&x| segundo.passar(primeiro.passar(x as f64)).powi(2)).collect();
    // Blocos de 0,4 s a cada 0,1 s. Uma fala mais curta que isso é um bloco só.
    let bloco = (TAXA * 4 / 10).min(energias.len());
    if bloco == 0 {
        return None;
    }
    let blocos: Vec<f64> =
        energias.windows(bloco).step_by(TAXA / 10).map(|b| b.iter().sum::<f64>() / bloco as f64).collect();
    let media = media_acima(&blocos, -70.0)?;
    media_acima(&blocos, lufs(media) - 10.0).map(lufs)
}

fn arredondar_pico(x: f32) -> f32 {
    let excesso = x.abs() - JOELHO;
    if excesso <= 0.0 {
        return x;
    }
    let folga = 1.0 - JOELHO;
    (JOELHO + folga * (excesso / folga).tanh()).copysign(x)
}

pub fn acabar(audio: &mut Vec<f32>) {
    let Some(atual) = volume(audio) else { return };
    let energias: Vec<f32> = audio.chunks(JANELA).map(|j| j.iter().map(|x| x * x).sum()).collect();
    let limiar = energias.iter().copied().fold(0.0, f32::max) * 10f32.powf(SILENCIO_DB as f32 / 10.0);
    let Some(primeira) = energias.iter().position(|&e| e > limiar) else { return };
    let ultima = energias.iter().rposition(|&e| e > limiar).unwrap_or(primeira);
    let inicio = (primeira * JANELA).saturating_sub(MARGEM_INICIO);
    let fim = (ultima + 1) * JANELA + MARGEM_FIM;
    audio.truncate(fim);
    audio.drain(..inicio);

    let db = ((ALVO_LUFS - atual) * CORRECAO).clamp(-GANHO_MAXIMO_DB, GANHO_MAXIMO_DB);
    let ganho = 10f32.powf(db as f32 / 20.0);
    for a in audio.iter_mut() {
        *a = arredondar_pico(*a * ganho);
    }
    let rampa = RAMPA.min(audio.len() / 2);
    let total = audio.len();
    for i in 0..rampa {
        let g = i as f32 / rampa as f32;
        audio[i] *= g;
        audio[total - 1 - i] *= g;
    }
    audio.resize(fim - inicio, 0.0); // completa com silêncio se o som foi até o fim
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tom(segundos: f32, amplitude: f32) -> Vec<f32> {
        (0..(segundos * TAXA as f32) as usize)
            .map(|i| amplitude * (i as f32 * 440.0 * std::f32::consts::TAU / TAXA as f32).sin())
            .collect()
    }

    #[test]
    fn aproxima_os_volumes() {
        let (mut baixo, mut alto) = (tom(2.0, 0.05), tom(2.0, 0.3));
        let antes = volume(&alto).unwrap() - volume(&baixo).unwrap();
        acabar(&mut baixo);
        acabar(&mut alto);
        let depois = volume(&alto).unwrap() - volume(&baixo).unwrap();
        assert!(antes > 15.0 && depois < 6.0, "{antes} {depois}");
    }

    #[test]
    fn deixa_margens_iguais_nas_bordas() {
        let mut audio = vec![0.0; TAXA];
        audio.extend(tom(1.0, 0.2));
        audio.extend(vec![0.0; TAXA]);
        acabar(&mut audio);
        assert_eq!(audio.len(), TAXA + MARGEM_INICIO + MARGEM_FIM);
        let mut sem_bordas = tom(1.0, 0.2);
        acabar(&mut sem_bordas);
        assert_eq!(sem_bordas.len(), TAXA + MARGEM_FIM);
    }

    #[test]
    fn nao_passa_do_limite_e_aceita_silencio() {
        let mut audio = tom(1.0, 0.02);
        audio.extend(tom(0.01, 0.9));
        acabar(&mut audio);
        assert!(audio.iter().all(|a| a.abs() <= 1.0));
        let mut mudo = vec![0.0; 1000];
        acabar(&mut mudo);
        assert_eq!(mudo.len(), 1000);
        acabar(&mut Vec::new());
    }
}
