// MMaps – voci naturali con Piper, direttamente nel browser.
//
// Piper è un programma libero che trasforma il testo in voce.
// Funziona così:
//   1. il testo diventa "fonemi" (i suoni della lingua) con piper_phonemize;
//   2. un modello (un file .onnx di circa 63 MB) trasforma i fonemi in voce;
//   3. suoniamo la voce con l'audio del browser.
// La prima volta ogni voce si scarica; poi resta nel browser e funziona anche senza internet.
//
// Voci scelte da piperhub.org (italiano), tutte con licenza libera:
//   Paola: voce ufficiale di Piper (rhasspy/piper-voices, MIT).
//   Serena: voce ufficiale di Piper, versione medium (rhasspy/piper-voices, MIT; registrazioni CC-BY-4.0).
//   Aurora: kirys79/piper_italiano (CC-BY-4.0).
//   Ugo: Einrich99/PiperTTS-UGO-Italian (CC-BY-4.0).

const Piper = (() => {
  const ORT = "https://cdn.jsdelivr.net/npm/onnxruntime-web@1.22.0/dist/";
  const FONEMI = "https://cdn.jsdelivr.net/npm/@diffusionstudio/piper-wasm@1.0.0/build/piper_phonemize";
  const HF = "https://huggingface.co/";
  const CACHE = "mmaps-voci-v1";

  const VOCI = [
    { id: "paola", nome: "Paola", descrizione: "donna",
      modello: HF + "rhasspy/piper-voices/resolve/main/it/it_IT/paola/medium/it_IT-paola-medium.onnx" },
    { id: "serena", nome: "Serena", descrizione: "donna",
      // Serena "medium": la stessa voce di Serena High, ma abbastanza leggera per il browser.
      // Prove del 28/11/2026 sul Mac: High = 10 s di calcolo per 5 s di voce (troppo lenta);
      // la versione int8 (Autognosi) non parte (usa ConvInteger, che il browser non ha);
      // la scheda grafica (WebGPU) non regge questo modello. Medium = circa 1 s per 4 s di voce.
      // Nell'app del telefono si può riprovare Serena High.
      modello: HF + "rhasspy/piper-voices/resolve/main/it/it_IT/serena/medium/it_IT-serena-medium.onnx" },
    { id: "aurora", nome: "Aurora", descrizione: "donna",
      modello: HF + "kirys79/piper_italiano/resolve/main/Aurora/it_IT-aurora-medium.onnx" },
    { id: "ugo", nome: "Ugo", descrizione: "uomo",
      modello: HF + "Einrich99/PiperTTS-UGO-Italian/resolve/main/medium/it_IT-ugo-medium.onnx" },
  ];

  // Funziona solo se il browser ha le cose che servono.
  const disponibile = "caches" in window && "AudioContext" in window && "WebAssembly" in window;

  // --- Caricare i programmi che servono (una volta sola) ---
  const scriptCaricati = {};
  function caricaScript(src) {
    if (!scriptCaricati[src]) {
      scriptCaricati[src] = new Promise((ok, errore) => {
        const s = document.createElement("script");
        s.src = src;
        s.onload = ok;
        s.onerror = () => errore(new Error("script " + src));
        document.head.appendChild(s);
      });
    }
    return scriptCaricati[src];
  }
  async function preparaProgrammi() {
    await Promise.all([caricaScript(ORT + "ort.min.js"), caricaScript(FONEMI + ".js")]);
    ort.env.wasm.wasmPaths = ORT;
    ort.env.wasm.numThreads = 1; // GitHub Pages non permette più "thread": uno basta
  }

  // --- Scaricare un file e tenerlo nel browser (Cache) ---
  // progresso(0..1) mentre scarica.
  async function scaricaFile(url, progresso) {
    const cache = await caches.open(CACHE);
    const salvato = await cache.match(url);
    if (salvato) return salvato.arrayBuffer();

    const risposta = await fetch(url);
    if (!risposta.ok) throw new Error("download " + risposta.status);
    const totale = Number(risposta.headers.get("content-length")) || 0;
    const lettore = risposta.body.getReader();
    const pezzi = [];
    let ricevuti = 0;
    for (;;) {
      const { done, value } = await lettore.read();
      if (done) break;
      pezzi.push(value);
      ricevuti += value.length;
      if (progresso && totale) progresso(ricevuti / totale);
    }
    const blob = new Blob(pezzi);
    await cache.put(url, new Response(blob));
    return blob.arrayBuffer();
  }

  async function giaScaricata(id) {
    const voce = VOCI.find((v) => v.id === id);
    if (!voce || !disponibile) return false;
    const cache = await caches.open(CACHE);
    return !!(await cache.match(voce.modello));
  }

  // --- La voce pronta per parlare ---
  let attuale = { id: null, sessione: null, config: null };
  let inPreparazione = null;

  async function prepara(id, progresso) {
    if (attuale.id === id) return;
    if (inPreparazione && inPreparazione.id === id) return inPreparazione.promessa;
    const voce = VOCI.find((v) => v.id === id);
    if (!voce) throw new Error("voce sconosciuta");
    const promessa = (async () => {
      await preparaProgrammi();
      const config = JSON.parse(new TextDecoder().decode(await scaricaFile(voce.modello + ".json")));
      const modello = await scaricaFile(voce.modello, progresso);
      const sessione = await ort.InferenceSession.create(modello, { executionProviders: ["wasm"] });
      attuale = { id, sessione, config };
    })();
    inPreparazione = { id, promessa };
    try {
      await promessa;
    } finally {
      inPreparazione = null;
    }
  }

  // Dal testo ai numeri dei fonemi, con piper_phonemize.
  function fonemi(testo, lingua) {
    return new Promise((ok, errore) => {
      createPiperPhonemize({
        print: (dati) => ok(JSON.parse(dati).phoneme_ids),
        printErr: (messaggio) => errore(new Error(messaggio)),
        locateFile: (file) => (file.endsWith(".wasm") ? FONEMI + ".wasm" : FONEMI + ".data"),
      }).then((modulo) => {
        modulo.callMain(["-l", lingua, "--input", JSON.stringify([{ text: testo }]), "--espeak_data", "/espeak-ng-data"]);
      }, errore);
    });
  }

  // Dal testo ai suoni (numeri tra -1 e 1).
  async function sintetizza(testo) {
    const { sessione, config } = attuale;
    const ids = await fonemi(testo.trim(), config.espeak.voice);
    const inf = config.inference;
    const ingressi = {
      input: new ort.Tensor("int64", ids, [1, ids.length]),
      input_lengths: new ort.Tensor("int64", [ids.length]),
      scales: new ort.Tensor("float32", [inf.noise_scale, inf.length_scale, inf.noise_w]),
    };
    if (config.num_speakers > 1) ingressi.sid = new ort.Tensor("int64", [0]);
    const { output } = await sessione.run(ingressi);
    return { suoni: output.data, frequenza: config.audio.sample_rate };
  }

  // --- Suonare ---
  let audio = null;
  let sorgente = null;

  function suona({ suoni, frequenza }) {
    if (!audio) audio = new AudioContext();
    if (audio.state === "suspended") audio.resume();
    const buffer = audio.createBuffer(1, suoni.length, frequenza);
    buffer.copyToChannel(suoni instanceof Float32Array ? suoni : Float32Array.from(suoni), 0);
    return new Promise((fine) => {
      sorgente = audio.createBufferSource();
      sorgente.buffer = buffer;
      sorgente.connect(audio.destination);
      sorgente.onended = () => { sorgente = null; fine(); };
      sorgente.start();
    });
  }

  let numeroLettura = 0;

  // Legge le frasi una dopo l'altra. Mentre suona una frase, prepara già la successiva.
  // quandoInizia(i) quando comincia la frase i. Restituisce quando ha finito (o è stata fermata).
  async function leggi(id, frasi, quandoInizia, progresso) {
    const mio = ++numeroLettura;
    await prepara(id, progresso);
    let prossima = sintetizza(frasi[0]);
    for (let i = 0; i < frasi.length; i++) {
      const pronta = await prossima;
      if (mio !== numeroLettura) return;
      if (i + 1 < frasi.length) prossima = sintetizza(frasi[i + 1]);
      quandoInizia(i);
      await suona(pronta);
      if (mio !== numeroLettura) return;
    }
  }

  function ferma() {
    numeroLettura++;
    if (sorgente) {
      try { sorgente.stop(); } catch { /* già fermo */ }
      sorgente = null;
    }
  }

  return { disponibile, VOCI, leggi, ferma, giaScaricata };
})();
