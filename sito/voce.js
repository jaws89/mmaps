// MMaps – la voce del navigatore.
//
// Usa le voci naturali di Piper (piper.js): Paola, Serena, Aurora, Ugo.
// Se Piper non funziona su questo computer, usa la voce del computer (più robotica),
// così il percorso si sente comunque.

const Voce = (() => {
  const CHIAVE = "mmaps-voce-piper"; // la voce scelta resta su questo computer
  const PREDEFINITA = "serena";
  const quandoCambiano = [];
  let avvisa = () => {};
  let inCorso = false;

  const disponibile = Piper.disponibile || "speechSynthesis" in window;

  function scelta() {
    const salvata = localStorage.getItem(CHIAVE);
    return Piper.VOCI.find((v) => v.id === salvata) || Piper.VOCI.find((v) => v.id === PREDEFINITA);
  }

  // --- Voce del computer, solo come riserva ---
  function vocePc() {
    if (!("speechSynthesis" in window)) return null;
    const it = speechSynthesis.getVoices().filter((v) => v.lang.replace("_", "-").toLowerCase().startsWith("it"));
    return it.find((v) => /premium|enhanced|migliorata/i.test(v.name)) || it.find((v) => /^alice/i.test(v.name)) || it[0] || null;
  }
  function leggiConPc(frasi, quandoInizia, allaFine) {
    if (!("speechSynthesis" in window)) { inCorso = false; allaFine(); return; }
    const v = vocePc();
    frasi.forEach((testo, i) => {
      const u = new SpeechSynthesisUtterance(testo);
      u.lang = "it-IT";
      if (v) u.voice = v;
      u.rate = 0.95;
      u.onstart = () => quandoInizia(i);
      if (i === frasi.length - 1) u.onend = () => { inCorso = false; allaFine(); };
      u.onerror = () => { inCorso = false; allaFine(); };
      speechSynthesis.speak(u);
    });
  }

  // Legge le frasi una dopo l'altra.
  // quandoInizia(i): quando comincia la frase numero i. allaFine(): quando finisce o la fermi.
  function leggi(frasi, quandoInizia, allaFine) {
    if (!frasi.length) return;
    ferma();
    inCorso = true;
    const voce = scelta();
    if (!Piper.disponibile) { leggiConPc(frasi, quandoInizia, allaFine); return; }

    let primaVolta = true;
    Piper.leggi(voce.id, frasi, (i) => {
      if (primaVolta) { primaVolta = false; avvisa(""); }
      quandoInizia(i);
    }, (parte) => {
      avvisa(`Scarico la voce ${voce.nome}: ${Math.round(parte * 100)}%. Serve solo la prima volta.`);
    }).then(() => {
      if (inCorso) { inCorso = false; allaFine(); }
    }).catch((errore) => {
      console.error(errore);
      if (!inCorso) return;
      avvisa(`La voce ${voce.nome} non funziona su questo computer: uso la voce del computer.`);
      leggiConPc(frasi, quandoInizia, allaFine);
    });
  }

  function ferma() {
    inCorso = false;
    Piper.ferma();
    if ("speechSynthesis" in window) speechSynthesis.cancel();
  }

  // --- Per la scelta "Voce navigatore" nella pagina ---
  function elenco() {
    return Piper.VOCI.map((v) => ({ nome: v.id, etichetta: `${v.nome} (${v.descrizione})` }));
  }
  function usa(id) {
    localStorage.setItem(CHIAVE, id);
    quandoCambiano.forEach((f) => f());
  }
  function prova() {
    leggi(["Dopo 300 metri, al semaforo, dove c'è la farmacia sulla destra, gira a destra in via della Moscova."],
      () => {}, () => {});
  }
  function seCambiano(funzione) { quandoCambiano.push(funzione); }
  // messaggio(testo): per scrivere nella pagina "Scarico la voce…". Testo vuoto = niente da dire.
  function alProgresso(funzione) { avvisa = funzione; }

  return {
    disponibile, leggi, ferma, prova, elenco, usa, seCambiano, alProgresso,
    inCorso: () => inCorso, nome: () => scelta().id,
  };
})();
