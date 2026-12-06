// MMaps – la mappa: disegno, segni di partenza e arrivo, ricerca indirizzi.

const Mappa = (() => {
  const MILANO = [9.19, 45.464];
  const notte = window.matchMedia("(prefers-color-scheme: dark)").matches;
  const STILE = notte
    ? "https://tiles.openfreemap.org/styles/dark"
    : "https://tiles.openfreemap.org/styles/positron";

  const mappa = new maplibregl.Map({
    container: "mappa",
    style: STILE,
    center: MILANO,
    zoom: 13,
    attributionControl: { compact: false },
  });
  // La bussola: se giri la mappa (tasto destro, o due dita sul telefono), un clic la rimette con il nord in alto.
  mappa.addControl(new maplibregl.NavigationControl({ showCompass: true }), "top-right");

  // Le altre vie ben visibili, per orientarsi (nella mappa chiara sono quasi bianche su grigio).
  mappa.on("load", () => {
    if (notte) return;
    const colore = (id, c) => { if (mappa.getLayer(id)) mappa.setPaintProperty(id, "line-color", c); };
    colore("highway_minor", "#FFFFFF");
    colore("highway_path", "#D3D1C7");
    ["highway_major_casing", "highway_motorway_casing", "highway_motorway_bridge_casing"].forEach((id) => colore(id, "#A9A79F"));
    const piccole = mappa.getLayer("highway_minor");
    if (piccole && !mappa.getLayer("mmaps_vie_bordo")) {
      mappa.addLayer({
        id: "mmaps_vie_bordo", type: "line", source: piccole.source, "source-layer": piccole.sourceLayer,
        filter: mappa.getFilter("highway_minor"), minzoom: piccole.minzoom || 0,
        layout: { "line-cap": "round", "line-join": "round" },
        paint: { "line-color": "#B4B2A9", "line-width": ["interpolate", ["exponential", 1.55], ["zoom"], 13, 3, 20, 24] },
      }, "highway_minor");
    }
    ["highway-name-minor", "highway-name-major", "highway-name-path"].forEach((id) => {
      if (!mappa.getLayer(id)) return;
      mappa.setPaintProperty(id, "text-color", "#3F3E3A");
      mappa.setPaintProperty(id, "text-halo-color", "#FFFFFF");
      mappa.setPaintProperty(id, "text-halo-width", 2);
    });
    if (mappa.getLayer("background")) mappa.setPaintProperty("background", "background-color", "#ECEBE6");
  });

  const pronta = new Promise((ok) => mappa.on("load", ok));

  // --- Segni di partenza e arrivo ---
  function creaSegno(tipo, lettera) {
    const el = document.createElement("div");
    el.className = "segno " + tipo;
    el.textContent = lettera;
    el.setAttribute("aria-label", tipo === "partenza" ? "Partenza" : "Arrivo");
    return new maplibregl.Marker({ element: el, draggable: true });
  }
  const segni = {
    partenza: creaSegno("partenza", "P"),
    arrivo: creaSegno("arrivo", "A"),
  };

  function metti(tipo, lngLat) {
    segni[tipo].setLngLat(lngLat).addTo(mappa);
  }
  function togli(tipo) {
    segni[tipo].remove();
  }
  function quandoSposti(tipo, fn) {
    segni[tipo].on("dragend", () => fn(segni[tipo].getLngLat()));
  }

  // --- Segni delle svolte ---
  let segniSvolte = [];
  function mettiSvolte(svolte, alClic) {
    segniSvolte.forEach((s) => s.remove());
    segniSvolte = [];
    svolte.forEach((sv, i) => {
      if (sv.leggera) return; // le curve leggere non hanno un segno
      const el = document.createElement("div");
      el.className = "segno svolta";
      el.textContent = String(sv.numero);
      el.addEventListener("click", (e) => { e.stopPropagation(); alClic(i); });
      segniSvolte.push(new maplibregl.Marker({ element: el }).setLngLat(sv.punto).addTo(mappa));
    });
  }

  // --- Etichette dei riferimenti (Eni, Esselunga, statue…) e semafori ---
  let segniRiferimenti = [];
  function togliRiferimenti() {
    segniRiferimenti.forEach((s) => s.remove());
    segniRiferimenti = [];
  }
  function mettiRiferimenti(scelte) {
    togliRiferimenti();
    scelte.forEach((sc) => {
      // Le note personali sono già sulla mappa (note.js): niente doppioni.
      if (sc.riferimento && !sc.riferimento.personale) {
        const el = document.createElement("div");
        el.className = "etichetta";
        el.textContent = sc.riferimento.etichetta;
        segniRiferimenti.push(
          new maplibregl.Marker({ element: el, anchor: "bottom", offset: [0, -6] })
            .setLngLat(sc.riferimento.punto).addTo(mappa)
        );
      }
      if (sc.semaforo) {
        const el = document.createElement("div");
        el.className = "semaforo";
        el.setAttribute("aria-label", "Semaforo");
        el.innerHTML = `<svg viewBox="0 0 12 24" aria-hidden="true">
          <rect x="0.5" y="0.5" width="11" height="23" rx="3" fill="#111418" stroke="#FFFFFF"/>
          <circle cx="6" cy="6" r="2.6" fill="#FF3B30"/>
          <circle cx="6" cy="12" r="2.6" fill="#FFCC00"/>
          <circle cx="6" cy="18" r="2.6" fill="#34C759"/></svg>`;
        segniRiferimenti.push(
          new maplibregl.Marker({ element: el }).setLngLat(sc.semaforo.punto).addTo(mappa)
        );
      }
    });
  }

  // --- Linea del percorso ---
  async function disegnaPercorso(coordinate) {
    await pronta;
    const dati = { type: "Feature", geometry: { type: "LineString", coordinates: coordinate } };
    const fonte = mappa.getSource("percorso");
    if (fonte) {
      fonte.setData(dati);
    } else {
      mappa.addSource("percorso", { type: "geojson", data: dati });
      mappa.addLayer({
        id: "percorso-bordo",
        type: "line",
        source: "percorso",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": notte ? "#FFFFFF" : "#111418", "line-width": 10, "line-opacity": 0.6 },
      });
      mappa.addLayer({
        id: "percorso-linea",
        type: "line",
        source: "percorso",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": "#FF5A1F", "line-width": 6 },
      });
    }
  }

  async function cancellaPercorso() {
    await pronta;
    const fonte = mappa.getSource("percorso");
    if (fonte) fonte.setData({ type: "FeatureCollection", features: [] });
    segniSvolte.forEach((s) => s.remove());
    segniSvolte = [];
    togliRiferimenti();
  }

  function inquadra(coordinate) {
    const box = coordinate.reduce(
      (b, c) => b.extend(c),
      new maplibregl.LngLatBounds(coordinate[0], coordinate[0])
    );
    mappa.fitBounds(box, { padding: 60, duration: 600 });
  }

  function vaiA(punto) {
    mappa.flyTo({ center: punto, zoom: 17, duration: 700 });
  }

  // --- Nome del punto dopo un clic (Nominatim di OpenStreetMap) ---
  // Regola d'uso di Nominatim: al massimo una richiesta al secondo.
  let ultimaRichiesta = 0;
  async function aspettaTurno() {
    const attesa = ultimaRichiesta + 1100 - Date.now();
    if (attesa > 0) await new Promise((r) => setTimeout(r, attesa));
    ultimaRichiesta = Date.now();
  }

  // --- Suggerimenti mentre scrivi (Photon, basato su OpenStreetMap) ---
  // Nominatim non permette i suggerimenti mentre si scrive: per quelli usiamo Photon.
  // Cerchiamo solo intorno a Milano; poi mettiamo prima Milano, poi i comuni più vicini.
  const ZONA_MILANO = "8.7,45.2,9.6,45.8"; // ovest, sud, est, nord
  // Fermate di bus e tram: hanno nomi come "Via Moscova - Corso Porta Nuova" e confondono.
  const DA_SALTARE = ["bus_stop", "platform", "stop_position", "tram_stop", "stop"];

  function distanzaDaMilano(p) {
    const dx = (p[0] - MILANO[0]) * 78000, dy = (p[1] - MILANO[1]) * 111000;
    return Math.hypot(dx, dy);
  }

  // Dal risultato di Photon a { punto, titolo, comune, nome (da mettere nel campo) }
  function descriviLuogo(f) {
    const p = f.properties;
    const indirizzo = p.street ? (p.housenumber ? `${p.street} ${p.housenumber}` : p.street) : null;
    const comune = p.city || p.town || p.village || p.county || "";
    let titolo, dettaglio, ordine;
    if (p.type === "house" && !p.name && indirizzo) {
      ordine = 0;                  // prima gli indirizzi con il civico
      titolo = indirizzo;          // un civico: "Via della Moscova 18"
      dettaglio = comune;
    } else if (p.name) {
      ordine = p.type === "street" ? 1 : 2; // poi le vie, poi negozi e luoghi
      titolo = p.name;             // una via, oppure un luogo con un nome
      dettaglio = indirizzo && p.type === "house" ? `${indirizzo}, ${comune}` : comune;
    } else {
      return null;
    }
    return {
      punto: f.geometry.coordinates,
      titolo,
      dettaglio,
      comune,
      ordine,
      nome: titolo,
      via: ordine === 1, // una via senza civico: dopo la scelta si scrive il numero
    };
  }

  // Restituisce fino a 5 luoghi. segnale: per annullare una ricerca vecchia.
  async function suggerisci(testo, segnale) {
    const url = new URL("https://photon.komoot.io/api/");
    url.searchParams.set("q", testo);
    url.searchParams.set("lat", MILANO[1]);
    url.searchParams.set("lon", MILANO[0]);
    url.searchParams.set("bbox", ZONA_MILANO);
    url.searchParams.set("limit", "12");
    const risposta = await fetch(url, { signal: segnale });
    if (!risposta.ok) throw new Error("ricerca");
    const dati = await risposta.json();

    const visti = new Set();
    const luoghi = [];
    for (const f of dati.features || []) {
      if (DA_SALTARE.includes(f.properties.osm_value)) continue;
      const l = descriviLuogo(f);
      if (!l) continue;
      const candidati = [l];
      // Un negozio con il civico ("Teatro Elfo Puccini, Corso Buenos Aires 33"):
      // aggiungiamo anche l'indirizzo da solo, nello stesso punto.
      const p = f.properties;
      if (l.ordine === 2 && p.street && p.housenumber) {
        candidati.unshift({ ...l, titolo: `${p.street} ${p.housenumber}`, dettaglio: l.comune,
          nome: `${p.street} ${p.housenumber}`, ordine: 0, via: false });
      }
      for (const c of candidati) {
        const chiave = (c.titolo + "|" + c.dettaglio).toLowerCase(); // la stessa via in più pezzi
        if (visti.has(chiave)) continue;
        visti.add(chiave);
        luoghi.push(c);
      }
    }
    // Prima Milano, poi gli altri comuni dal più vicino.
    // Senza numeri: prima le vie. Con un numero: prima gli indirizzi con il civico. Poi negozi e luoghi.
    const conNumero = /\d/.test(testo);
    const posto = (l) => l.ordine === 1 ? (conNumero ? 1 : 0) : l.ordine === 0 ? (conNumero ? 0 : 1) : 2;
    const milano = luoghi.filter((l) => l.comune === "Milano")
      .sort((a, b) => posto(a) - posto(b));
    const altri = luoghi.filter((l) => l.comune !== "Milano")
      .sort((a, b) => posto(a) - posto(b) || distanzaDaMilano(a.punto) - distanzaDaMilano(b.punto));
    return [...milano, ...altri].slice(0, 6);
  }

  // "Cerca" senza scegliere un suggerimento: prende il primo.
  async function cercaIndirizzo(testo) {
    const luoghi = await suggerisci(testo);
    return luoghi.length ? luoghi[0] : null;
  }

  async function nomeDelPunto(punto) {
    try {
      await aspettaTurno();
      const url = new URL("https://nominatim.openstreetmap.org/reverse");
      url.searchParams.set("lon", punto[0]);
      url.searchParams.set("lat", punto[1]);
      url.searchParams.set("format", "jsonv2");
      url.searchParams.set("zoom", "18");
      url.searchParams.set("accept-language", "it");
      const risposta = await fetch(url);
      if (!risposta.ok) return null;
      return nomeBreve(await risposta.json());
    } catch {
      return null;
    }
  }

  // conNome = true: se il luogo ha un nome (per esempio "Stazione Centrale") usa quello.
  // Dopo un clic sulla mappa invece usiamo la via, più utile di un nome di ufficio.
  function nomeBreve(r, conNome = false) {
    const a = r.address || {};
    if (conNome && r.name) return r.name;
    const via = a.road || a.pedestrian || a.cycleway || a.footway || a.square;
    if (via) return a.house_number ? `${via} ${a.house_number}` : via;
    return (r.display_name || "").split(",").slice(0, 2).join(",");
  }

  return {
    mappa, metti, togli, quandoSposti, mettiSvolte, mettiRiferimenti,
    disegnaPercorso, cancellaPercorso, inquadra, vaiA,
    cercaIndirizzo, suggerisci, nomeDelPunto, aspettaTurno,
  };
})();
