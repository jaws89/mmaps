// MMaps – collega i pezzi: campi, clic sulla mappa, calcolo e riassunto.

(() => {
  const $ = (id) => document.getElementById(id);
  const campi = { partenza: $("partenza"), arrivo: $("arrivo") };
  const cursore = $("svolte");
  const parchi = $("parchi");
  const stato = $("stato");

  const punti = { partenza: null, arrivo: null };
  let numeroCalcolo = 0;
  let ultimo = null; // l'ultimo percorso calcolato, per la voce
  let attesa = null;

  function scriviStato(testo, errore = false) {
    stato.textContent = testo;
    stato.classList.toggle("errore", errore);
  }

  // --- Mettere partenza e arrivo ---
  async function imposta(tipo, punto, nome) {
    punti[tipo] = punto;
    Mappa.metti(tipo, punto);
    if (nome) {
      campi[tipo].value = nome;
    } else {
      campi[tipo].value = "Punto sulla mappa";
      Mappa.nomeDelPunto(punto).then((n) => {
        if (n && punti[tipo] === punto) campi[tipo].value = n;
      });
    }
    Preferiti.aggiorna(); // mostra "+ Salva questo indirizzo" se serve
    calcolaPresto();
  }

  Mappa.mappa.on("click", (e) => {
    const punto = [e.lngLat.lng, e.lngLat.lat];
    // Dopo "Nuova nota", il clic serve a mettere la nota.
    if (Note.inAggiunta()) {
      Note.chiedi(punto);
      pulsanteNota.textContent = "Nuova nota";
      scriviStato("Scrivi la nota e premi Invio.");
      return;
    }
    // Primo clic: partenza. Poi: arrivo (un nuovo clic sposta l'arrivo).
    imposta(punti.partenza ? "arrivo" : "partenza", punto);
  });

  ["partenza", "arrivo"].forEach((tipo) => {
    Mappa.quandoSposti(tipo, (ll) => imposta(tipo, [ll.lng, ll.lat]));

    $("form-" + tipo).addEventListener("submit", async (e) => {
      e.preventDefault();
      const testo = campi[tipo].value.trim();
      if (!testo) return;
      scriviStato("Cerco l'indirizzo…");
      try {
        const trovato = await Mappa.cercaIndirizzo(testo);
        if (!trovato) {
          scriviStato("Non trovo questo indirizzo. Prova a scriverlo in un altro modo.", true);
          return;
        }
        Mappa.vaiA(trovato.punto);
        imposta(tipo, trovato.punto, trovato.nome);
      } catch {
        scriviStato("La ricerca non risponde. Riprova tra poco.", true);
      }
    });
  });

  // --- Preferiti (Casa, Ufficio, …) ---
  Preferiti.avvia({
    puntoAttuale: (tipo) => punti[tipo],
    usa: (tipo, punto, nome) => {
      if (!punti.partenza || !punti.arrivo) Mappa.vaiA(punto);
      imposta(tipo, punto, nome);
    },
  });

  // --- Cursore e interruttore ---
  function testoCursore() {
    const v = Number(cursore.value);
    if (v < 34) return "Poche svolte";
    if (v < 67) return "Equilibrio tra svolte e lunghezza";
    return "Tante svolte";
  }
  cursore.addEventListener("input", () => cursore.setAttribute("aria-valuetext", testoCursore()));
  cursore.addEventListener("change", calcolaPresto);
  parchi.addEventListener("change", calcolaPresto);

  // --- Ricomincia ---
  $("ricomincia").addEventListener("click", () => {
    ["partenza", "arrivo"].forEach((tipo) => {
      punti[tipo] = null;
      campi[tipo].value = "";
      Mappa.togli(tipo);
    });
    Preferiti.aggiorna();
    Mappa.cancellaPercorso();
    $("numeri").hidden = true;
    $("elenco").innerHTML = "";
    $("frasi").hidden = true;
    fermaVoce();
    $("ascolta").hidden = true;
    ultimo = null;
    scriviStato("Scegli la partenza. Fai clic sulla mappa o cerca un indirizzo.");
  });

  // --- Riferimenti personali (note) ---
  const pulsanteNota = $("nuova-nota");
  pulsanteNota.addEventListener("click", () => {
    const attiva = !Note.inAggiunta();
    Note.attiva(attiva);
    pulsanteNota.textContent = attiva ? "Annulla nota" : "Nuova nota";
    scriviStato(attiva
      ? "Fai clic sulla mappa dove vuoi mettere la nota."
      : "Scegli la partenza. Fai clic sulla mappa o cerca un indirizzo.");
  });
  // Quando aggiungi o togli una nota, le frasi del percorso si aggiornano.
  Note.avvia(() => { if (punti.partenza && punti.arrivo) calcolaPresto(); });

  // --- Voce: "Ascolta il percorso" ---
  const pulsanteAscolta = $("ascolta");

  function togliEvidenza() {
    document.querySelectorAll("#elenco li.in-lettura").forEach((li) => li.classList.remove("in-lettura"));
  }
  function fermaVoce() {
    Voce.ferma();
    togliEvidenza();
    pulsanteAscolta.textContent = "Ascolta il percorso";
  }

  pulsanteAscolta.addEventListener("click", () => {
    if (Voce.inCorso()) { fermaVoce(); return; }
    if (!ultimo) return;
    const { risultato, vai } = ultimo;
    const righe = $("elenco").children;
    const spostamento = risultato.viaPartenza ? 1 : 0; // la prima frase è "Parti da…"
    pulsanteAscolta.textContent = "Ferma la voce";
    Voce.leggi(
      risultato.frasi,
      (i) => {
        // Mentre la voce legge, evidenzia la svolta e la mostra sulla mappa.
        togliEvidenza();
        const li = righe[i];
        if (li) {
          li.classList.add("in-lettura");
          li.scrollIntoView({ block: "nearest", behavior: "smooth" });
        }
        const n = i - spostamento;
        if (n >= 0 && n < risultato.svolte.length) vai(n);
      },
      () => {
        togliEvidenza();
        pulsanteAscolta.textContent = "Ascolta il percorso";
      }
    );
  });

  // --- Calcolo ---
  function calcolaPresto() {
    clearTimeout(attesa);
    attesa = setTimeout(calcola, 250);
  }

  async function calcola() {
    if (!punti.partenza) {
      scriviStato("Scegli la partenza. Fai clic sulla mappa o cerca un indirizzo.");
      return;
    }
    if (!punti.arrivo) {
      scriviStato("Ora scegli l'arrivo.");
      return;
    }
    const mio = ++numeroCalcolo;
    fermaVoce();
    $("ascolta").hidden = true;
    scriviStato("Calcolo il percorso…");
    try {
      const percorso = await Percorso.calcola(punti.partenza, punti.arrivo, {
        cursore: Number(cursore.value),
        parchi: parchi.checked,
      });
      if (mio !== numeroCalcolo) return; // nel frattempo è partito un calcolo più nuovo

      const risultato = Svolte.prepara(percorso);
      await Mappa.disegnaPercorso(percorso.coordinate);
      Mappa.inquadra(percorso.coordinate);
      const vai = (i) => Mappa.vaiA(risultato.svolte[i].punto);
      Mappa.mettiSvolte(risultato.svolte, vai);

      $("n-svolte").textContent = risultato.contate;
      const km = percorso.lunghezza / 1000;
      if (km < 1) {
        $("lunghezza").textContent = Math.round(percorso.lunghezza);
        $("unita").textContent = "m";
      } else {
        $("lunghezza").textContent = km.toFixed(1).replace(".", ",");
        $("unita").textContent = "km";
      }
      $("numeri").hidden = false;
      Svolte.scriviElenco($("elenco"), risultato, vai);
      $("frasi").hidden = true; // le frasi tornano quando arrivano nomi e riferimenti

      let fraseFinale = risultato.leggere
        ? `Più ${risultato.leggere} curve leggere, scritte in grigio.`
        : "Tocca una svolta per vederla sulla mappa.";

      // Nomi delle vie e riferimenti arrivano dopo qualche secondo.
      scriviStato("Cerco i nomi delle vie e i riferimenti…");
      let osm = null;
      try {
        osm = await Osm.chiedi(percorso.coordinate);
      } catch {
        osm = null; // Overpass non risponde: i nomi arrivano da Nominatim, senza riferimenti
      }
      if (mio !== numeroCalcolo) return;
      const nomi = await Nomi.trova(risultato, osm && osm.vie, () => mio === numeroCalcolo);
      if (mio !== numeroCalcolo) return;
      risultato.viaPartenza = nomi[0] || null;
      risultato.svolte.forEach((s, i) => { s.via = nomi[i + 1] || null; });

      // Le tue note valgono sempre, anche se OpenStreetMap non risponde.
      const trovati = [...(osm ? osm.riferimenti : []), ...Note.perRiferimenti()];
      const scelte = Riferimenti.scegli(risultato.svolte, trovati, risultato);
      risultato.svolte.forEach((s, i) => Object.assign(s, scelte[i]));
      Mappa.mettiRiferimenti(scelte);
      if (!osm) {
        fraseFinale = "I riferimenti non sono arrivati: i server di OpenStreetMap sono occupati. Riprova tra poco.";
      }
      Svolte.scriviElenco($("elenco"), risultato, vai);
      Svolte.scriviFrasi($("frasi-testo"), risultato.frasi);
      ultimo = { risultato, vai };
      $("ascolta").hidden = !Voce.disponibile;
      $("frasi").hidden = false;
      scriviStato(fraseFinale);
    } catch (e) {
      if (mio !== numeroCalcolo) return;
      console.error(e);
      scriviStato("Non riesco a calcolare il percorso. Prova a spostare un po' i punti.", true);
    }
  }
})();
