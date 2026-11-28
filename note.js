// MMaps – riferimenti personali: le tue note sulla mappa, come "il cancello rosso".
// Hanno la precedenza su tutti gli altri riferimenti (regola del CLAUDE.md).
// Per ora si salvano in questo browser. Nella fase 4 andranno nel database.

const Note = (() => {
  const CHIAVE = "mmaps-note";
  let segni = [];
  let inAggiunta = false;
  let alCambio = () => {};
  let finestra = null; // il riquadro aperto sulla mappa

  function leggi() {
    try {
      return JSON.parse(localStorage.getItem(CHIAVE)) || [];
    } catch {
      return [];
    }
  }
  function scrivi(lista) {
    localStorage.setItem(CHIAVE, JSON.stringify(lista));
  }

  function bottone(testo, classe) {
    const b = document.createElement("button");
    b.type = "button";
    b.className = classe;
    b.textContent = testo;
    return b;
  }

  function chiudiFinestra() {
    if (finestra) finestra.remove();
    finestra = null;
  }
  function apriFinestra(punto, contenuto) {
    chiudiFinestra();
    finestra = new maplibregl.Popup({ closeButton: false, maxWidth: "340px", offset: 14 })
      .setLngLat(punto)
      .setDOMContent(contenuto)
      .addTo(Mappa.mappa);
  }

  // Disegna tutte le note sulla mappa, in un'etichetta scura.
  function disegna() {
    segni.forEach((s) => s.remove());
    segni = leggi().map((n) => {
      const el = document.createElement("div");
      el.className = "etichetta personale";
      el.textContent = n.testo;
      el.title = "La tua nota";
      el.addEventListener("click", (e) => {
        e.stopPropagation(); // non deve diventare partenza o arrivo
        mostraNota(n);
      });
      return new maplibregl.Marker({ element: el, anchor: "bottom", offset: [0, -6] })
        .setLngLat(n.punto)
        .addTo(Mappa.mappa);
    });
  }

  // Clic su una nota: la mostra, con il pulsante per toglierla.
  function mostraNota(n) {
    const box = document.createElement("div");
    box.className = "finestra-nota";
    const testo = document.createElement("p");
    testo.className = "azione";
    testo.textContent = n.testo;
    const riga = document.createElement("div");
    riga.className = "riga";
    const togli = bottone("Togli la nota", "pulsante secondario");
    const chiudi = bottone("Chiudi", "pulsante secondario");
    togli.addEventListener("click", () => {
      scrivi(leggi().filter((x) => x.id !== n.id));
      chiudiFinestra();
      disegna();
      alCambio();
    });
    chiudi.addEventListener("click", chiudiFinestra);
    riga.append(togli, chiudi);
    box.append(testo, riga);
    apriFinestra(n.punto, box);
  }

  // Dopo "Nuova nota" e un clic sulla mappa: chiede il testo.
  function chiedi(punto) {
    inAggiunta = false;
    document.getElementById("mappa").classList.remove("in-aggiunta");
    const box = document.createElement("div");
    box.className = "finestra-nota";
    const campo = document.createElement("input");
    campo.type = "text";
    campo.placeholder = "Per esempio: il cancello rosso";
    campo.maxLength = 40;
    campo.setAttribute("aria-label", "Testo della nota");
    const riga = document.createElement("div");
    riga.className = "riga";
    const salva = bottone("Salva", "pulsante secondario");
    const annulla = bottone("Annulla", "pulsante secondario");

    function conferma() {
      const testo = campo.value.trim();
      if (!testo) { campo.focus(); return; }
      const lista = leggi();
      lista.push({ id: Date.now(), testo, punto });
      scrivi(lista);
      chiudiFinestra();
      disegna();
      alCambio();
    }
    salva.addEventListener("click", conferma);
    annulla.addEventListener("click", chiudiFinestra);
    campo.addEventListener("keydown", (e) => {
      if (e.key === "Enter") { e.preventDefault(); conferma(); }
      if (e.key === "Escape") { e.preventDefault(); chiudiFinestra(); }
    });
    riga.append(salva, annulla);
    box.append(campo, riga);
    apriFinestra(punto, box);
    campo.focus();
  }

  function attiva(si) {
    inAggiunta = si;
    document.getElementById("mappa").classList.toggle("in-aggiunta", si);
  }

  // Le note, nel formato usato da riferimenti.js.
  function perRiferimenti() {
    return leggi().map((n) => ({ punto: n.punto, tags: { mmaps_nota: n.testo }, id: "nota" + n.id }));
  }

  // alCambio(): chiamata quando aggiungi o togli una nota (per ricalcolare le frasi).
  function avvia(funzione) {
    alCambio = funzione;
    disegna();
  }

  return { avvia, attiva, chiedi, perRiferimenti, inAggiunta: () => inAggiunta };
})();
