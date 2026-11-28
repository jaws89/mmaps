// MMaps – legge le frasi del percorso con la voce italiana del computer.
// Usa la sintesi vocale del browser: è gratis e funziona senza internet.

const Voce = (() => {
  const disponibile = "speechSynthesis" in window;
  let voce = null;
  let inCorso = false;
  const CHIAVE = "mmaps-voce"; // la voce scelta resta su questo computer (ogni computer ha voci sue)
  const quandoCambiano = [];

  // Le voci italiane migliori, in ordine. Le voci "buffe" del Mac (Grandma, Rocko…)
  // non vengono scelte da sole, ma si possono scegliere dall'elenco.
  const PREFERITE = [/premium|enhanced|migliorata|siri/i, /^alice/i, /^federica/i, /^luca/i, /^paola/i, /google/i];
  const BUFFE = /grandma|grandpa|rocko|eddy|flo|reed|sandy|shelley/i;

  function italiane() {
    if (!disponibile) return [];
    return speechSynthesis.getVoices()
      .filter((v) => v.lang.replace("_", "-").toLowerCase().startsWith("it"));
  }

  function migliore(elenco) {
    const serie = elenco.filter((v) => !BUFFE.test(v.name));
    for (const regola of PREFERITE) {
      const trovata = serie.find((v) => regola.test(v.name));
      if (trovata) return trovata;
    }
    return serie[0] || elenco[0] || null;
  }

  function scegliVoce() {
    const elenco = italiane();
    const salvata = localStorage.getItem(CHIAVE);
    voce = (salvata && elenco.find((v) => v.name === salvata)) || migliore(elenco);
    quandoCambiano.forEach((f) => f());
  }
  if (disponibile) {
    scegliVoce();
    // Alcuni browser caricano le voci dopo un attimo.
    speechSynthesis.addEventListener("voiceschanged", scegliVoce);
  }

  // Per l'elenco "Voce" nella pagina: i nomi delle voci italiane, le "serie" prima.
  function elenco() {
    return italiane()
      .map((v) => ({
        nome: v.name,
        etichetta: v.name.replace(/\s*\(.*\)\s*$/, ""), // "Eddy (italiano (Italia))" → "Eddy"
        buffa: BUFFE.test(v.name),
      }))
      .sort((a, b) => a.buffa - b.buffa || a.nome.localeCompare(b.nome));
  }
  function usa(nome) {
    localStorage.setItem(CHIAVE, nome);
    scegliVoce();
  }
  function prova() {
    leggi(["Dopo 300 metri, al semaforo, dove c'è la farmacia sulla destra, gira a destra in via della Moscova."],
      () => {}, () => {});
  }
  function seCambiano(funzione) { quandoCambiano.push(funzione); }

  // Legge le frasi una dopo l'altra.
  // quandoInizia(i): chiamata quando comincia la frase numero i.
  // allaFine(): chiamata quando ha finito o quando la fermi.
  function leggi(frasi, quandoInizia, allaFine) {
    if (!disponibile || !frasi.length) return;
    ferma();
    inCorso = true;
    frasi.forEach((testo, i) => {
      const u = new SpeechSynthesisUtterance(testo);
      u.lang = "it-IT";
      if (voce) u.voice = voce;
      u.rate = 0.95; // un po' più lenta del normale, per ricordare meglio
      u.onstart = () => quandoInizia(i);
      if (i === frasi.length - 1) {
        u.onend = () => { inCorso = false; allaFine(); };
      }
      u.onerror = () => { inCorso = false; allaFine(); };
      speechSynthesis.speak(u);
    });
  }

  function ferma() {
    if (!disponibile) return;
    inCorso = false;
    speechSynthesis.cancel();
  }

  return {
    disponibile, leggi, ferma, prova, elenco, usa, seCambiano,
    inCorso: () => inCorso, nome: () => voce && voce.name,
  };
})();
