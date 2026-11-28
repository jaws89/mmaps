// MMaps – legge le frasi del percorso con la voce italiana del computer.
// Usa la sintesi vocale del browser: è gratis e funziona senza internet.

const Voce = (() => {
  const disponibile = "speechSynthesis" in window;
  let voce = null;
  let inCorso = false;

  // Le voci italiane migliori, in ordine. Le voci "buffe" del Mac (Grandma, Rocko…) sono escluse.
  const PREFERITE = [/premium|enhanced|migliorata|siri/i, /^alice/i, /^federica/i, /^luca/i, /^paola/i, /google/i];
  const BUFFE = /grandma|grandpa|rocko|eddy|flo|reed|sandy|shelley/i;

  function scegliVoce() {
    if (!disponibile) return;
    const italiane = speechSynthesis.getVoices()
      .filter((v) => v.lang.replace("_", "-").toLowerCase().startsWith("it"))
      .filter((v) => !BUFFE.test(v.name));
    voce = null;
    for (const regola of PREFERITE) {
      voce = italiane.find((v) => regola.test(v.name));
      if (voce) break;
    }
    voce = voce || italiane[0] || null;
  }
  if (disponibile) {
    scegliVoce();
    // Alcuni browser caricano le voci dopo un attimo.
    speechSynthesis.addEventListener("voiceschanged", scegliVoce);
  }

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

  return { disponibile, leggi, ferma, inCorso: () => inCorso, nome: () => voce && voce.name };
})();
