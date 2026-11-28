// MMaps – i riferimenti visibili vicino a ogni svolta.
// Regole dal CLAUDE.md:
//   - priorità alta: benzinai e supermercati con insegna, McDonald's, farmacie,
//     metro, statue e monumenti, chiese, passaggi a livello, concessionari con marchio;
//   - priorità media: banche, ospedali, scuole, distributori senza marchio;
//   - priorità bassa: il resto;
//   - semafori e piazze si aggiungono a parte ("al semaforo", "in piazza X").

const Riferimenti = (() => {
  const PERSONALE = 10, ALTA = 3, MEDIA = 2, BASSA = 1;
  const FAST_FOOD_NOTI = /mcdonald|burger king|kfc/i;

  // Distanza in metri tra due punti [lon, lat].
  function distanza(a, b) {
    const R = 6371000, rad = Math.PI / 180;
    const dLat = (b[1] - a[1]) * rad, dLon = (b[0] - a[0]) * rad;
    const h = Math.sin(dLat / 2) ** 2 +
      Math.cos(a[1] * rad) * Math.cos(b[1] * rad) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(h));
  }

  // Abbreviazioni frequenti nei nomi di Milano: "P.ta Venezia" → "Porta Venezia".
  const ABBREVIAZIONI = [
    [/\bP\.ta\b/g, "Porta"], [/\bP\.za\b/g, "Piazza"], [/\bP\.le\b/g, "Piazzale"],
    [/\bV\.le\b/g, "Viale"], [/\bC\.so\b/g, "Corso"], [/\bStaz\.\s?/g, "Stazione "],
  ];
  function espandi(nome) {
    if (!nome) return nome;
    return ABBREVIAZIONI.reduce((n, [da, a]) => n.replace(da, a), nome);
  }

  // Dai dati di OpenStreetMap a: { etichetta (per la mappa), frase (per il riassunto), priorita }
  function descrivi(t) {
    // Le tue note: precedenza su tutto.
    if (t.mmaps_nota) {
      return { etichetta: t.mmaps_nota, frase: t.mmaps_nota, priorita: PERSONALE, personale: true };
    }
    const marchio = espandi(t.brand || t.name);
    const nome = espandi(t.name);

    if (t.amenity === "fuel") {
      return marchio
        ? { etichetta: marchio, frase: `il distributore ${marchio}`, priorita: t.brand ? ALTA : MEDIA }
        : { etichetta: "Distributore", frase: "un distributore di benzina", priorita: MEDIA };
    }
    if (t.shop === "supermarket" && marchio) {
      return { etichetta: marchio, frase: `il supermercato ${marchio}`, priorita: ALTA };
    }
    if (t.shop === "car") {
      return marchio
        ? { etichetta: marchio, frase: `il concessionario ${marchio}`, priorita: t.brand ? ALTA : MEDIA }
        : { etichetta: "Concessionario", frase: "un concessionario di auto", priorita: MEDIA };
    }
    if (t.amenity === "fast_food" && marchio) {
      return { etichetta: marchio, frase: marchio, priorita: FAST_FOOD_NOTI.test(marchio) ? ALTA : BASSA };
    }
    if (t.amenity === "pharmacy") {
      return { etichetta: "Farmacia", frase: "la farmacia", priorita: ALTA };
    }
    if (t.railway === "subway_entrance" || t.station === "subway") {
      return { etichetta: nome ? `M ${nome}` : "Metro", frase: nome ? `la metro ${nome}` : "l'ingresso della metro", priorita: ALTA };
    }
    if (t.railway === "station") {
      return { etichetta: nome || "Stazione", frase: nome ? `la stazione ${nome}` : "la stazione", priorita: ALTA };
    }
    if (t.railway === "level_crossing") {
      return { etichetta: "Passaggio a livello", frase: "il passaggio a livello", priorita: ALTA };
    }
    if (t.historic || t.tourism === "artwork") {
      const statua = t.artwork_type === "statue" || t.memorial === "statue" || t.historic === "statue";
      const tipo = statua ? "statua" : "monumento";
      if (nome && /^(monumento|statua|busto|lapide|fontana)\b/i.test(nome)) {
        // "Monumento a Cavour" → "il monumento a Cavour"
        const primo = nome.split(" ")[0].toLowerCase();
        const articolo = ["statua", "lapide", "fontana"].includes(primo) ? "la" : "il";
        return { etichetta: nome, frase: `${articolo} ${primo}${nome.slice(primo.length)}`, priorita: ALTA };
      }
      return nome
        ? { etichetta: nome, frase: statua ? `la statua di ${nome}` : `il monumento ${nome}`, priorita: ALTA }
        : { etichetta: tipo === "statua" ? "Statua" : "Monumento", frase: `${statua ? "una statua" : "un monumento"}`, priorita: statua ? ALTA : MEDIA };
    }
    if (t.amenity === "place_of_worship") {
      if (!nome) return { etichetta: "Chiesa", frase: "una chiesa", priorita: ALTA };
      // "Chiesa di San Babila" → "la chiesa di San Babila"
      const primo = nome.split(" ")[0].toLowerCase();
      const frase = ["chiesa", "basilica", "parrocchia", "cappella"].includes(primo)
        ? `la ${primo}${nome.slice(primo.length)}`
        : nome;
      return { etichetta: nome, frase, priorita: ALTA };
    }
    if (t.amenity === "bank" && marchio) {
      return { etichetta: marchio, frase: `la banca ${marchio}`, priorita: MEDIA };
    }
    if (t.amenity === "hospital") {
      return { etichetta: nome || "Ospedale", frase: nome ? `l'ospedale ${nome}` : "l'ospedale", priorita: MEDIA };
    }
    if ((t.amenity === "school" || t.amenity === "university") && nome) {
      return { etichetta: nome, frase: nome, priorita: MEDIA };
    }
    if ((t.amenity === "cinema" || t.amenity === "theatre") && nome) {
      return { etichetta: nome, frase: `il ${t.amenity === "cinema" ? "cinema" : "teatro"} ${nome}`, priorita: MEDIA };
    }
    if (t.amenity === "post_office") {
      return { etichetta: "Poste", frase: "l'ufficio postale", priorita: MEDIA };
    }
    if (t.shop && marchio) {
      return { etichetta: marchio, frase: marchio, priorita: BASSA };
    }
    return null;
  }

  // Da che lato si vede il riferimento, mentre arrivi alla svolta: "destra" o "sinistra".
  // Usa la direzione degli ultimi 20 metri prima della svolta.
  function lato(risultato, s, punto) {
    const { coordinate: coord, progressivo } = risultato;
    const mLon = Math.cos(s.punto[1] * Math.PI / 180);
    const metri = (a, b) => [(b[0] - a[0]) * mLon, b[1] - a[1]];
    let dir = metri(Nomi.puntoA(coord, progressivo, s.km - 20), s.punto);
    if (Math.hypot(dir[0], dir[1]) < 1e-6) {
      // Svolta proprio all'inizio: usiamo la direzione dopo la svolta.
      dir = metri(s.punto, Nomi.puntoA(coord, progressivo, s.km + 20));
    }
    const verso = metri(s.punto, punto);
    const prodotto = dir[0] * verso[1] - dir[1] * verso[0];
    return prodotto > 0 ? "sinistra" : "destra";
  }

  // Per ogni svolta: { riferimento, semaforo, piazza }
  //   riferimento: { punto, etichetta, frase } oppure null
  //   semaforo: { punto } oppure null
  //   piazza: nome della piazza oppure null
  function scegli(svolte, trovati, risultato) {
    const usati = new Set(); // lo stesso riferimento non si ripete (per esempio i vari ingressi della metro)
    return svolte.map((s) => {
      let migliore = null, voto = -Infinity, semaforo = null, piazza = null, dPiazza = Infinity;
      for (const r of trovati) {
        const d = distanza(s.punto, r.punto);
        const t = r.tags;
        if (t.highway === "traffic_signals") {
          if (d <= 25 && (!semaforo || d < semaforo.d)) semaforo = { punto: r.punto, d };
          continue;
        }
        if (t.place === "square") {
          if (d <= 40 && t.name && d < dPiazza) { piazza = t.name; dPiazza = d; }
          continue;
        }
        if (d > 50) continue;
        const desc = descrivi(t);
        if (!desc || usati.has(desc.etichetta)) continue;
        // Prima la priorità, poi la vicinanza alla svolta.
        const v = desc.priorita * 100 - d;
        if (v > voto) { voto = v; migliore = { ...desc, punto: r.punto, id: r.id, distanza: d }; }
      }
      if (migliore) {
        usati.add(migliore.etichetta);
        migliore.lato = lato(risultato, s, migliore.punto);
      }
      return { riferimento: migliore, semaforo, piazza };
    });
  }

  return { scegli };
})();
