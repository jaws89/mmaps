// MMaps – collega i pezzi: campi, clic sulla mappa, calcolo e riassunto.

(() => {
  const $ = (id) => document.getElementById(id);
  const campi = { partenza: $("partenza"), arrivo: $("arrivo") };
  const cursore = $("svolte");
  const parchi = $("parchi");
  const ciclabili = $("ciclabili");
  const modoPiedi = $("modo-piedi");
  const modoBici = $("modo-bici");
  // A piedi le ciclabili non contano: l'interruttore sparisce.
  const aggiornaModo = () => { $("campo-ciclabili").hidden = modoPiedi.checked; aggiornaScelte(); };
  // La riga chiusa delle scelte: "Bici, poche svolte".
  function aggiornaScelte() {
    const v = Number($("svolte").value);
    const svolte = v < 34 ? "poche svolte" : v < 67 ? "svolte in equilibrio" : "tante svolte";
    $("scelte-riassunto").textContent = `${$("modo-piedi").checked ? "A piedi" : "Bici"}, ${svolte}`;
  }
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
  // ricalcola = false quando riapriamo un percorso salvato (è già calcolato).
  async function imposta(tipo, punto, nome, ricalcola = true) {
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
    if (ricalcola) calcolaPresto();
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

    // --- Suggerimenti mentre scrivi: via e civico, con il comune ---
    const campo = campi[tipo];
    const lista = $("suggerimenti-" + tipo);
    let timer = null, controllo = null, luoghi = [], scelto = -1;
    let viaScelta = null; // la via scelta: ora si aspetta il civico

    function chiudiSuggerimenti() {
      lista.hidden = true;
      lista.innerHTML = "";
      campo.setAttribute("aria-expanded", "false");
      campo.removeAttribute("aria-activedescendant");
      luoghi = [];
      scelto = -1;
    }
    function mostraSuggerimenti() {
      lista.innerHTML = "";
      if (viaScelta) {
        const aiuto = document.createElement("li");
        aiuto.className = "aiuto-civico";
        aiuto.setAttribute("role", "presentation");
        aiuto.textContent = "Ora scrivi il numero civico.";
        lista.appendChild(aiuto);
      }
      luoghi.forEach((l, i) => {
        const li = document.createElement("li");
        li.id = `suggerimento-${tipo}-${i}`;
        li.setAttribute("role", "option");
        li.setAttribute("aria-selected", String(i === scelto));
        if (l.mio) li.className = "mio"; // i preferiti: sfondo grigio
        const titolo = document.createElement("span");
        titolo.className = "azione";
        titolo.textContent = l.titolo;
        const dettaglio = document.createElement("span");
        dettaglio.className = "vicino";
        dettaglio.textContent = l.dettaglio;
        const testi = document.createElement("span");
        testi.className = "testi";
        testi.append(titolo, dettaglio);
        li.append(testi);
        if (l.mio) {
          // La × per togliere il preferito.
          const togli = document.createElement("button");
          togli.type = "button";
          togli.className = "togli";
          togli.textContent = "×";
          togli.setAttribute("aria-label", `Togli ${l.titolo}`);
          togli.addEventListener("mousedown", (e) => e.preventDefault());
          togli.addEventListener("click", async (e) => {
            e.stopPropagation();
            try { await Archivio.preferiti.togli(l.id); } catch { scriviStato("Non riesco a togliere il preferito. Controlla internet.", true); }
            luoghi = luoghi.filter((x) => x !== l);
            mostraSuggerimenti();
          });
          li.append(togli);
        }
        li.addEventListener("mousedown", (e) => e.preventDefault()); // il campo resta attivo
        li.addEventListener("click", () => scegli(l));
        lista.appendChild(li);
      });
      lista.hidden = luoghi.length === 0 && !viaScelta;
      campo.setAttribute("aria-expanded", String(luoghi.length > 0));
      if (scelto >= 0) campo.setAttribute("aria-activedescendant", `suggerimento-${tipo}-${scelto}`);
    }
    function scegli(l) {
      // Una via: il campo resta aperto, con il cursore in fondo, per scrivere il civico.
      if (l.via) {
        viaScelta = l;
        campo.value = l.nome + " ";
        campo.focus();
        campo.setSelectionRange(campo.value.length, campo.value.length);
        mostraCivici();
        return;
      }
      viaScelta = null;
      chiudiSuggerimenti();
      Mappa.vaiA(l.punto);
      imposta(tipo, l.punto, l.nome);
    }

    // I tuoi preferiti che iniziano con quello che scrivi ("ca" → Casa), con l'indirizzo sotto.
    function preferitiSimili(testo) {
      const t = testo.toLowerCase();
      return Archivio.preferiti.righe()
        .filter((p) => p.nome.toLowerCase().startsWith(t))
        .map((p) => ({ id: p.id, punto: p.punto, titolo: p.nome, dettaglio: p.indirizzo || "Preferito", nome: p.nome, mio: true }));
    }

    // Dopo la via: i civici di quella via, più "Va bene così" (senza numero).
    function mostraCivici() {
      clearTimeout(timer);
      if (controllo) controllo.abort();
      const v = viaScelta;
      const senzaNumero = { punto: v.punto, titolo: "Va bene così", dettaglio: `${v.nome}, senza numero`, nome: v.nome };
      const testo = campo.value.trim();
      luoghi = [senzaNumero];
      scelto = -1;
      mostraSuggerimenti();
      if (testo.length <= v.nome.length) return;
      timer = setTimeout(async () => {
        controllo = new AbortController();
        try {
          const trovati = await Mappa.suggerisci(testo, controllo.signal);
          const civici = trovati.filter((l) => l.ordine === 0 &&
            l.titolo.toLowerCase().startsWith(v.nome.toLowerCase()) && (!v.comune || l.comune === v.comune));
          // Alcune vie sulla mappa non hanno i civici: lo diciamo, e si va al centro della via.
          luoghi = civici.length ? [...civici.slice(0, 5), senzaNumero]
            : [{ ...senzaNumero, dettaglio: `Non trovo questo numero sulla mappa. Vado in ${v.nome}.` }];
          mostraSuggerimenti();
        } catch { /* resta "Va bene così" */ }
      }, 300);
    }

    campo.addEventListener("input", () => {
      clearTimeout(timer);
      if (controllo) controllo.abort();
      const testo = campo.value.trim();
      // Se cancelli la via scelta, si ricomincia dalla via.
      if (viaScelta && !campo.value.startsWith(viaScelta.nome)) viaScelta = null;
      if (viaScelta) { mostraCivici(); return; }
      if (!testo) { mostraPreferiti(); return; }
      // Prima i preferiti: subito, anche dopo una lettera sola.
      const miei = preferitiSimili(testo);
      luoghi = miei;
      scelto = -1;
      if (miei.length) mostraSuggerimenti(); else chiudiSuggerimenti();
      if (testo.length < 3) return;
      // Poi le vie: aspettiamo una piccola pausa nella scrittura, per non chiedere a ogni lettera.
      timer = setTimeout(async () => {
        controllo = new AbortController();
        try {
          const vie = await Mappa.suggerisci(testo, controllo.signal);
          luoghi = [...miei, ...vie].slice(0, 6);
          scelto = -1;
          mostraSuggerimenti();
        } catch (err) {
          if (err.name !== "AbortError" && !miei.length) chiudiSuggerimenti();
        }
      }, 300);
    });
    // Campo vuoto: la tendina mostra subito i tuoi preferiti.
    function mostraPreferiti() {
      luoghi = preferitiSimili("");
      scelto = -1;
      if (luoghi.length) mostraSuggerimenti(); else chiudiSuggerimenti();
    }
    campo.addEventListener("focus", () => { if (!campo.value.trim()) mostraPreferiti(); });
    campo.addEventListener("keydown", (e) => {
      if (lista.hidden) return;
      if (e.key === "ArrowDown") { e.preventDefault(); scelto = Math.min(scelto + 1, luoghi.length - 1); mostraSuggerimenti(); }
      if (e.key === "ArrowUp") { e.preventDefault(); scelto = Math.max(scelto - 1, 0); mostraSuggerimenti(); }
      if (e.key === "Enter" && scelto >= 0) { e.preventDefault(); scegli(luoghi[scelto]); }
      if (e.key === "Escape") { e.preventDefault(); chiudiSuggerimenti(); }
    });
    campo.addEventListener("blur", () => setTimeout(() => { if (document.activeElement !== campo) chiudiSuggerimenti(); }, 150));

    $("form-" + tipo).addEventListener("submit", async (e) => {
      e.preventDefault();
      clearTimeout(timer);
      // Se c'è già un elenco, "Cerca" prende il primo suggerimento.
      if (luoghi.length) { scegli(luoghi[0]); return; }
      chiudiSuggerimenti();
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
    indirizzoAttuale: (tipo) => {
      const testo = campi[tipo].value.trim();
      return testo && testo !== "Punto sulla mappa" ? testo.slice(0, 120) : null;
    },
    usa: (tipo, punto, nome) => {
      if (!punti.partenza || !punti.arrivo) Mappa.vaiA(punto);
      imposta(tipo, punto, nome);
    },
    avvisa: scriviStato,
  });

  // --- Cursore e interruttore ---
  function testoCursore() {
    const v = Number(cursore.value);
    if (v < 34) return "Poche svolte";
    if (v < 67) return "Equilibrio tra svolte e lunghezza";
    return "Tante svolte";
  }
  cursore.addEventListener("input", () => { cursore.setAttribute("aria-valuetext", testoCursore()); aggiornaScelte(); });
  cursore.addEventListener("change", calcolaPresto);
  parchi.addEventListener("change", calcolaPresto);
  ciclabili.addEventListener("change", calcolaPresto);
  [modoBici, modoPiedi].forEach((m) => m.addEventListener("change", () => { aggiornaModo(); calcolaPresto(); }));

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
    nascondiSalva();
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
  Note.avvia(() => { if (punti.partenza && punti.arrivo) calcolaPresto(); }, scriviStato);

  // --- Voce: scegliere quale voce, e provarla ---
  function riempiVoci() {
    const voci = Voce.elenco();
    const menu = $("voce");
    $("scelta-voce").hidden = !voci.length;
    menu.innerHTML = "";
    for (const v of voci) {
      const o = document.createElement("option");
      o.value = v.nome;
      o.textContent = v.etichetta;
      o.selected = v.nome === Voce.nome();
      menu.appendChild(o);
    }
  }
  Voce.seCambiano(riempiVoci);
  // "Scarico la voce Serena: 40%…": la prima volta che una voce parla.
  let statoPrimaDellaVoce = null;
  Voce.alProgresso((testo) => {
    if (testo) {
      if (statoPrimaDellaVoce === null) statoPrimaDellaVoce = stato.textContent;
      scriviStato(testo);
    } else if (statoPrimaDellaVoce !== null) {
      scriviStato(statoPrimaDellaVoce);
      statoPrimaDellaVoce = null;
    }
  });
  riempiVoci();
  $("voce").addEventListener("change", () => { Voce.usa($("voce").value); Voce.prova(); });
  $("prova-voce").addEventListener("click", () => Voce.prova());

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

  // --- Mostrare un percorso (appena calcolato o riaperto) ---
  function scriviNumeri(risultato) {
    $("n-svolte").textContent = risultato.contate;
    const km = risultato.lunghezza / 1000;
    if (km < 1) {
      $("lunghezza").textContent = Math.round(risultato.lunghezza);
      $("unita").textContent = "m";
    } else {
      $("lunghezza").textContent = km.toFixed(1).replace(".", ",");
      $("unita").textContent = "km";
    }
    $("numeri").hidden = false;
  }

  // giaSalvato = true quando lo riapriamo da "I miei percorsi".
  function mostra(risultato, frase, giaSalvato = false) {
    const vai = (i) => Mappa.vaiA(risultato.svolte[i].punto);
    Mappa.mettiSvolte(risultato.svolte, vai);
    Mappa.mettiRiferimenti(risultato.svolte.map((s) => ({
      riferimento: s.riferimento || null, semaforo: s.semaforo || null,
    })));
    scriviNumeri(risultato);
    Svolte.scriviElenco($("elenco"), risultato, vai);
    Svolte.scriviFrasi($("frasi-testo"), risultato.frasi);
    ultimo = { risultato, vai };
    $("ascolta").hidden = !Voce.disponibile;
    $("salva-percorso").hidden = giaSalvato;
    $("frasi").hidden = false;
    scriviStato(frase);
  }

  // --- Salva e invia al telefono ---
  function nascondiSalva() {
    $("salva-percorso").hidden = true;
  }

  // Un tocco solo: niente nome da scrivere. Il nome è l'indirizzo di arrivo.
  $("salva-percorso").addEventListener("click", () => {
    if (!Archivio.chi()) {
      scriviStato("Per mandarlo al telefono, prima fai l'accesso: scrivi la tua email a sinistra, sotto Ricomincia.", true);
      $("email").focus();
      return;
    }
    salvaPercorso();
  });

  const sei = (n) => Math.round(n * 1e6) / 1e6; // 6 decimali bastano (circa 10 cm)

  async function salvaPercorso() {
    if (!ultimo) return;
    const nome = (campi.arrivo.value.trim() || "Percorso").slice(0, 60);
    $("salva-percorso").hidden = true; // niente doppioni con un secondo tocco
    const r = ultimo.risultato;
    const dati = {
      coordinate: r.coordinate.map((c) => [sei(c[0]), sei(c[1])]),
      svolte: r.svolte.map((s) => ({
        punto: s.punto, km: s.km, testo: s.testo, dopo: s.dopo, angolo: s.angolo,
        rotonda: s.rotonda, leggera: s.leggera, numero: s.numero, via: s.via || null,
        riferimento: s.riferimento || null, semaforo: s.semaforo || null, piazza: s.piazza || null,
      })),
      viaPartenza: r.viaPartenza, finale: r.finale,
      contate: r.contate, leggere: r.leggere, lunghezza: r.lunghezza,
    };
    scriviStato("Lo mando al telefono…");
    try {
      const id = await Archivio.percorsi.salva({
        nome,
        partenza: { punto: punti.partenza, nome: campi.partenza.value },
        arrivo: { punto: punti.arrivo, nome: campi.arrivo.value },
        impostazioni: { cursore: Number(cursore.value), parchi: parchi.checked, ciclabili: ciclabili.checked, aPiedi: modoPiedi.checked },
        svolte: r.contate,
        lunghezza: Math.round(r.lunghezza),
        dati,
      });
      // La notifica al telefono: se non arriva, il percorso c'è comunque quando apri l'app.
      let telefoni = 0;
      try { telefoni = await Archivio.percorsi.avvisaTelefono(id); } catch (e) { console.error(e); }
      scriviStato(telefoni
        ? `Mandato al telefono: "${nome}". Guarda la notifica.`
        : `Salvato: "${nome}". Lo trovi nell'app, in "Percorsi recenti".`);
      aggiornaPercorsi();
    } catch (e) {
      console.error(e);
      $("salva-percorso").hidden = false;
      scriviStato("Non riesco a mandarlo. Controlla internet e riprova.", true);
    }
  }

  // --- I miei percorsi ---
  const dataScritta = (d) => new Date(d).toLocaleDateString("it-IT", { day: "numeric", month: "long", year: "numeric" });

  async function aggiornaPercorsi() {
    if (!Archivio.chi()) { $("percorsi").hidden = true; return; }
    $("percorsi").hidden = false;
    let lista = [];
    try {
      lista = await Archivio.percorsi.elenca();
    } catch (e) {
      console.error(e);
      $("percorsi-vuoto").textContent = "Non riesco a leggere i percorsi. Riprova tra poco.";
      $("percorsi-vuoto").hidden = false;
      return;
    }
    $("percorsi-vuoto").textContent = "Non hai ancora salvato nessun percorso.";
    $("percorsi-vuoto").hidden = lista.length > 0;
    const ul = $("percorsi-elenco");
    ul.innerHTML = "";
    for (const p of lista) {
      const li = document.createElement("li");
      li.className = "percorso";
      const testo = document.createElement("span");
      testo.className = "percorso-testo";
      const nome = document.createElement("span");
      nome.className = "azione";
      nome.textContent = p.nome;
      const info = document.createElement("span");
      info.className = "vicino";
      info.textContent = `${dataScritta(p.creato)}, ${p.svolte} svolte, ${Svolte.metriScritti(p.lunghezza)}`;
      testo.append(nome, info);
      const cancella = document.createElement("button");
      cancella.type = "button";
      cancella.className = "chip-togli";
      cancella.textContent = "×";
      cancella.setAttribute("aria-label", `Cancella ${p.nome}`);
      cancella.title = `Cancella ${p.nome}`;
      cancella.addEventListener("click", async (e) => {
        e.stopPropagation(); // non deve aprire il percorso
        if (!confirm(`Cancellare il percorso "${p.nome}"? Non si potrà recuperare.`)) return;
        try { await Archivio.percorsi.cancella(p.id); } catch { scriviStato("Non riesco a cancellare. Riprova.", true); }
        aggiornaPercorsi();
      });
      li.append(testo, cancella);
      li.addEventListener("click", () => apriPercorso(p.id));
      ul.appendChild(li);
    }
  }

  async function apriPercorso(id) {
    scriviStato("Apro il percorso…");
    let p;
    try {
      p = await Archivio.percorsi.apri(id);
    } catch (e) {
      console.error(e);
      scriviStato("Non riesco ad aprire il percorso. Riprova.", true);
      return;
    }
    numeroCalcolo++; // ferma un eventuale calcolo in corso
    clearTimeout(attesa);
    fermaVoce();
    nascondiSalva();
    cursore.value = p.impostazioni.cursore;
    parchi.checked = !!p.impostazioni.parchi;
    ciclabili.checked = !!p.impostazioni.ciclabili;
    (p.impostazioni.aPiedi ? modoPiedi : modoBici).checked = true;
    aggiornaModo();
    imposta("partenza", p.partenza.punto, p.partenza.nome, false);
    imposta("arrivo", p.arrivo.punto, p.arrivo.nome, false);
    const r = p.dati;
    await Mappa.disegnaPercorso(r.coordinate);
    Mappa.inquadra(r.coordinate);
    mostra(r, `Percorso "${p.nome}", salvato il ${dataScritta(p.creato)}.`, true);
    $("mappa").scrollIntoView({ behavior: "smooth", block: "start" });
  }

  // --- Accesso ---
  function aggiornaAccesso(u) {
    $("form-accesso").hidden = !!u;
    $("dentro").hidden = !u;
    $("chi").textContent = u ? u.email : "";
  }

  async function caricaListe() {
    try {
      await Promise.all([Archivio.preferiti.carica(), Archivio.note.carica()]);
    } catch (e) {
      console.error(e);
      scriviStato("Non riesco a leggere preferiti e note dal database. Riprova tra poco.", true);
    }
    Preferiti.aggiorna();
    Note.disegna();
    aggiornaPercorsi();
  }

  $("form-accesso").addEventListener("submit", async (e) => {
    e.preventDefault();
    const email = $("email").value.trim();
    if (!email) { $("email").focus(); return; }
    scriviStato("Mando l'email…");
    try {
      await Archivio.mandaLink(email);
      scriviStato(`Ti ho mandato un'email a ${email}. Aprila e tocca il link: tornerai qui, già dentro.`);
    } catch (err) {
      console.error(err);
      scriviStato("Non riesco a mandare l'email. Riprova tra qualche minuto.", true);
    }
  });
  $("esci").addEventListener("click", () => Archivio.esci());

  Archivio.quandoCambia(async (u) => {
    aggiornaAccesso(u);
    await caricaListe();
    if (u) scriviStato(`Sei dentro. Ora puoi salvare i percorsi.`);
  });

  (async () => {
    const u = await Archivio.avvia();
    aggiornaAccesso(u);
    await caricaListe();
  })();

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
    nascondiSalva();
    scriviStato("Calcolo il percorso…");
    try {
      const percorso = await Percorso.calcola(punti.partenza, punti.arrivo, {
        cursore: Number(cursore.value),
        parchi: parchi.checked,
        ciclabili: ciclabili.checked,
        aPiedi: modoPiedi.checked,
      });
      if (mio !== numeroCalcolo) return; // nel frattempo è partito un calcolo più nuovo

      const risultato = Svolte.prepara(percorso);
      risultato.lunghezza = percorso.lunghezza;
      await Mappa.disegnaPercorso(percorso.coordinate);
      Mappa.inquadra(percorso.coordinate);
      const vai = (i) => Mappa.vaiA(risultato.svolte[i].punto);
      Mappa.mettiSvolte(risultato.svolte, vai);

      scriviNumeri(risultato);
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
      if (!osm) {
        fraseFinale = "I riferimenti non sono arrivati: i server di OpenStreetMap sono occupati. Riprova tra poco.";
      }
      mostra(risultato, fraseFinale);
    } catch (e) {
      if (mio !== numeroCalcolo) return;
      console.error(e);
      scriviStato("Non riesco a calcolare il percorso. Prova a spostare un po' i punti.", true);
    }
  }
})();
