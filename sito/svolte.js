// MMaps – dalle indicazioni di BRouter all'elenco delle svolte da ricordare.

const Svolte = (() => {
  // Codici delle indicazioni di BRouter.
  const TESTI = {
    2: "gira a sinistra",
    3: "gira leggermente a sinistra",
    4: "fai una svolta stretta a sinistra",
    5: "gira a destra",
    6: "gira leggermente a destra",
    7: "fai una svolta stretta a destra",
    // Mai "tieni la sinistra": in bici non ci si sposta tra le corsie (Codice della strada).
    8: "al bivio segui la strada a sinistra",
    9: "al bivio segui la strada a destra",
    10: "fai inversione a U",
    11: "fai inversione a U",
    12: "fai inversione a U",
    17: "esci a sinistra",
    18: "esci a destra",
  };
  const ROTONDA = [14, 15];
  // Curve leggere: le mostriamo, ma non le contiamo come svolte.
  const LEGGERE = [3, 6, 8, 9];
  // "Prosegui", "fuori percorso", "linea retta": da ignorare.
  const IGNORA = [1, 13, 16];

  const ORDINALI = ["prima", "seconda", "terza", "quarta", "quinta", "sesta"];

  // Distanza in metri tra due punti [lon, lat].
  function distanza(a, b) {
    const R = 6371000;
    const rad = Math.PI / 180;
    const dLat = (b[1] - a[1]) * rad;
    const dLon = (b[0] - a[0]) * rad;
    const h = Math.sin(dLat / 2) ** 2 +
      Math.cos(a[1] * rad) * Math.cos(b[1] * rad) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(h));
  }

  function metriScritti(m) {
    if (m < 1000) return `${Math.max(10, Math.round(m / 10) * 10)} m`;
    return `${(m / 1000).toFixed(1).replace(".", ",")} km`;
  }

  // Una curva (per esempio una curva a U) fatta di tante svolte vicine dalla stessa parte
  // diventa una sola indicazione, così la voce non dice "gira a destra" ogni 10 metri.
  // Stessa regola dell'app (Calcolo.kt, unisciCurve).
  function unisciCurve(lista) {
    const gruppi = [];
    for (const s of lista) {
      const g = gruppi[gruppi.length - 1];
      const a = s.angolo;
      const stessaParte = g && a && !s.rotonda &&
        g.every((x) => !x.rotonda && x.angolo && Math.sign(x.angolo) === Math.sign(a));
      if (g && stessaParte && s.km - g[g.length - 1].km <= 40 && s.km - g[0].km <= 150) g.push(s);
      else gruppi.push([s]);
    }
    return gruppi.map((g) => {
      if (g.length === 1) return g[0];
      const totale = g.reduce((t, x) => t + (x.angolo || 0), 0);
      const lato = totale < 0 ? "sinistra" : "destra";
      const ampio = Math.abs(totale);
      return {
        ...g[0],
        testo: ampio >= 150 ? `segui la curva a U verso ${lato}` : `segui la curva verso ${lato}`,
        angolo: Math.max(-180, Math.min(180, totale)),
        leggera: ampio < 40,
      };
    });
  }

  // Restituisce { svolte: [...], contate, leggere }
  function prepara(percorso) {
    const coord = percorso.coordinate;
    // Distanza dall'inizio per ogni punto della linea.
    const progressivo = [0];
    for (let i = 1; i < coord.length; i++) {
      progressivo.push(progressivo[i - 1] + distanza(coord[i - 1], coord[i]));
    }

    const svolte = [];
    let ultimoPunto = 0;
    for (const v of percorso.indicazioni) {
      const [indice, codice, uscita, , angolo] = v;
      if (IGNORA.includes(codice)) continue;
      const rotonda = ROTONDA.includes(codice);
      // BRouter a volte dice "leggermente" anche quando la curva è ampia: guardiamo l'angolo vero.
      const ampia = ([3, 6].includes(codice) && Math.abs(angolo) >= 40) || ([8, 9].includes(codice) && Math.abs(angolo) >= 55);
      let testo;
      if (rotonda) {
        const n = ORDINALI[uscita - 1] || `numero ${uscita}`;
        // Uscita 0: BRouter non sa il numero. Diciamo solo di passare la rotonda.
        testo = uscita < 1 ? "alla rotonda segui la linea arancione" : `alla rotonda prendi la ${n} uscita`;
      } else {
        testo = ampia ? (angolo < 0 ? "gira a sinistra" : "gira a destra")
          : TESTI[codice] || (angolo < 0 ? "gira a sinistra" : "gira a destra");
      }
      const i = Math.min(indice, coord.length - 1);
      const dopo = progressivo[i] - ultimoPunto;
      ultimoPunto = progressivo[i];
      svolte.push({
        punto: coord[i],
        km: progressivo[i], // metri dall'inizio del percorso
        testo,
        dopo,
        angolo: rotonda ? null : Number(angolo) || 0,
        rotonda,
        leggera: LEGGERE.includes(codice) && !ampia,
      });
    }
    // Curve fatte di tante svolte vicine dalla stessa parte: una sola indicazione.
    const unite = unisciCurve(svolte);
    svolte.length = 0;
    svolte.push(...unite);
    let prima = 0;
    svolte.forEach((s) => { s.dopo = s.km - prima; prima = s.km; });
    ultimoPunto = svolte.length ? svolte[svolte.length - 1].km : 0;
    let n = 0;
    svolte.forEach((s) => { if (!s.leggera) s.numero = ++n; });
    const finale = progressivo[progressivo.length - 1] - ultimoPunto;
    const leggere = svolte.filter((s) => s.leggera).length;
    return {
      svolte, contate: svolte.length - leggere, leggere, finale,
      coordinate: coord, progressivo,
      viaPartenza: null, // i nomi delle vie arrivano dopo (nomi.js)
    };
  }

  // Una freccia semplice: parte dal basso, va su, poi piega nella direzione della svolta.
  function freccia(angolo) {
    if (angolo === null) {
      return `<svg class="freccia" viewBox="0 0 40 40" aria-hidden="true">
        <circle cx="20" cy="17" r="8" fill="none" stroke="currentColor" stroke-width="4"/>
        <path d="M20 37 V25" stroke="currentColor" stroke-width="4" stroke-linecap="round"/>
      </svg>`;
    }
    const a = Math.max(-170, Math.min(170, angolo)) * Math.PI / 180;
    const sx = 20, sy = 21, lung = 13;
    const tx = sx + Math.sin(a) * lung, ty = sy - Math.cos(a) * lung;
    // Punta della freccia
    const dx = Math.sin(a), dy = -Math.cos(a);
    const px = -dy, py = dx;
    const p1 = `${tx + dx * 6},${ty + dy * 6}`;
    const p2 = `${tx + px * 6},${ty + py * 6}`;
    const p3 = `${tx - px * 6},${ty - py * 6}`;
    return `<svg class="freccia" viewBox="0 0 40 40" aria-hidden="true">
      <path d="M20 37 V${sy} L${tx.toFixed(1)} ${ty.toFixed(1)}" fill="none"
            stroke="currentColor" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/>
      <polygon points="${p1} ${p2} ${p3}" fill="currentColor"/>
    </svg>`;
  }

  function maiuscolaIniziale(t) {
    return t.charAt(0).toUpperCase() + t.slice(1);
  }

  // I nomi arrivano da OpenStreetMap: li "ripuliamo" prima di metterli nella pagina.
  function pulito(testo) {
    return String(testo).replace(/[&<>"']/g, (c) => ({
      "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
    })[c]);
  }

  // Distanze per la voce: "530 metri", "1,2 chilometri".
  function metriParlati(m) {
    if (m < 1000) return `${Math.max(10, Math.round(m / 10) * 10)} metri`;
    return `${(m / 1000).toFixed(1).replace(".", ",")} chilometri`;
  }

  // Oltre questa distanza diciamo "prosegui dritto per…" (rettilineo lungo).
  const RETTILINEO = 800;

  // Le parti di ogni svolta, usate sia per l'elenco sia per la frase parlata.
  function parti(s, viaPrima) {
    const nuovaVia = s.via && s.via !== viaPrima;
    const inVia = nuovaVia ? ` in ${Nomi.scritta(s.via)}` : "";
    let azione = s.testo + inVia;
    // In bici, da una strada grande o veloce: si resta sempre a destra (Codice della strada).
    if (s.grande === "indiretta") azione = `mantieni la destra fino all'incrocio. Lì fermati e gira a sinistra${inVia}`;
    if (s.grande === "destra-grande") azione = `mantieni la destra. Al prossimo incrocio gira a destra${inVia}`;
    const luogo = [];
    if (s.piazza) luogo.push(`in ${Nomi.scritta(s.piazza)}`);
    if (s.semaforo) luogo.push("al semaforo");
    let rif = null;
    if (s.riferimento) {
      rif = s.riferimento.lato
        ? `${s.riferimento.frase} sulla ${s.riferimento.lato}`
        : s.riferimento.frase;
    }
    return { azione, luogo, rif };
  }

  // Una frase completa, da leggere ad alta voce. Per esempio:
  // "Dopo 530 metri, al semaforo, dove c'è la metro Palestro sulla sinistra,
  //  gira a sinistra in corso Venezia."
  function fraseParlata(s, p) {
    const inizio = s.dopo >= RETTILINEO
      ? `Prosegui dritto per ${metriParlati(s.dopo)}. Poi`
      : `Dopo ${metriParlati(s.dopo)}`;
    const pezzi = [inizio, ...p.luogo];
    if (p.rif) pezzi.push(`dove c'è ${p.rif}`);
    return `${pezzi.join(", ")}, ${p.azione}.`;
  }

  // Righe corte per l'elenco (un'azione e un riferimento per riga, come chiede il CLAUDE.md).
  function righeElenco(s, p) {
    const distanza = s.dopo >= RETTILINEO
      ? `Dritto per ${metriScritti(s.dopo)}`
      : `Dopo ${metriScritti(s.dopo)}`;
    const righe = [`<span class="distanza">${pulito(distanza)}</span>`,
      `<span class="azione">${pulito(maiuscolaIniziale(p.azione))}.</span>`];
    if (p.luogo.length) righe.push(`<span class="vicino">${pulito(maiuscolaIniziale(p.luogo.join(", ")))}.</span>`);
    if (p.rif) righe.push(`<span class="vicino">${pulito(maiuscolaIniziale(p.rif))}.</span>`);
    return righe.join("");
  }

  // Scrive l'elenco nella pagina e prepara le frasi parlate (risultato.frasi).
  // alClic(i) viene chiamato quando si tocca una svolta.
  function scriviElenco(lista, risultato, alClic) {
    lista.innerHTML = "";
    const frasi = [];

    if (risultato.viaPartenza) {
      const frase = `Parti da ${Nomi.scritta(risultato.viaPartenza)}.`;
      frasi.push(frase);
      const inizio = document.createElement("li");
      inizio.innerHTML = `<span class="num"></span>
        <span class="testo-svolta"><span class="azione">${pulito(frase)}</span></span>`;
      lista.appendChild(inizio);
    }

    let viaPrima = risultato.viaPartenza;
    risultato.svolte.forEach((s, i) => {
      const p = parti(s, viaPrima);
      if (s.via) viaPrima = s.via;
      s.parlata = fraseParlata(s, p);
      frasi.push(s.parlata);

      const li = document.createElement("li");
      if (s.leggera) li.classList.add("leggera");
      li.title = s.parlata;
      li.innerHTML = `
        <span class="num">${s.leggera ? "" : s.numero}</span>
        ${freccia(s.angolo)}
        <span class="testo-svolta">${righeElenco(s, p)}</span>`;
      li.addEventListener("click", () => alClic(i));
      lista.appendChild(li);
    });

    const fraseFine = `Dopo ${metriParlati(risultato.finale)} sei arrivato.`;
    frasi.push(fraseFine);
    const fine = document.createElement("li");
    fine.innerHTML = `<span class="num"></span>
      <span class="testo-svolta"><span class="azione">Dopo ${metriScritti(risultato.finale)} sei arrivato.</span></span>`;
    lista.appendChild(fine);

    risultato.frasi = frasi;
    return frasi;
  }

  // Il percorso in frasi, una per riga (per controllarlo e, nel passo 5, per la voce).
  function scriviFrasi(contenitore, frasi) {
    contenitore.innerHTML = frasi.map((f) => `<p>${pulito(f)}</p>`).join("");
  }

  return { prepara, scriviElenco, scriviFrasi, metriScritti };
})();
