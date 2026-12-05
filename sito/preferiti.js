// MMaps – luoghi preferiti (Casa, Ufficio, …) per partenza e arrivo.
// Si salvano con archivio.js: nel database se hai fatto l'accesso, altrimenti in questo browser.
//
// Ordine di lettura sotto ogni campo:
//   1. i preferiti (Casa, Ufficio…)
//   2. "+ Salva questo indirizzo", solo dopo aver scelto un punto nuovo.

const Preferiti = (() => {
  const TIPI = ["partenza", "arrivo"];
  let opzioni = null;
  const inScrittura = { partenza: false, arrivo: false };
  const aperto = { partenza: false, arrivo: false }; // il menu "Indirizzi salvati" è aperto

  const leggi = () => Archivio.preferiti.righe();

  function errore() {
    if (opzioni && opzioni.avvisa) opzioni.avvisa("Non riesco a salvare il preferito. Controlla internet e riprova.", true);
  }

  function stessoPunto(a, b) {
    return Math.abs(a[0] - b[0]) < 1e-5 && Math.abs(a[1] - b[1]) < 1e-5;
  }

  function bottone(testo, classe) {
    const b = document.createElement("button");
    b.type = "button"; // dentro un form: non deve far partire la ricerca
    b.className = classe;
    b.textContent = testo;
    return b;
  }

  // Ridisegna i preferiti e il "Salva" sotto i due campi.
  function aggiorna() {
    TIPI.forEach(disegnaTipo);
  }

  function disegnaTipo(tipo) {
    const zona = document.getElementById("preferiti-" + tipo);
    zona.innerHTML = "";
    const lista = leggi();

    // Una riga piccola e grigia (secondo piano): "Indirizzi salvati" apre il menu, "+ Salva" salva.
    const riga = document.createElement("div");
    riga.className = "riga-salvati";
    const apri = bottone(aperto[tipo] ? "Indirizzi salvati ▴" : "Indirizzi salvati ▾", "link-salvati");
    apri.setAttribute("aria-expanded", String(aperto[tipo]));
    apri.addEventListener("click", () => { aperto[tipo] = !aperto[tipo]; disegnaTipo(tipo); });
    riga.appendChild(apri);
    zona.appendChild(riga);

    // Il menu dei salvati: grigio chiaro; oltre 10 indirizzi si scorre dentro.
    if (aperto[tipo]) {
      const menu = document.createElement("ul");
      menu.className = "menu-salvati";
      if (!lista.length) {
        const vuoto = document.createElement("li");
        vuoto.className = "vuoto";
        vuoto.textContent = 'Nessun indirizzo salvato. Scegli un indirizzo e premi "+ Salva".';
        menu.appendChild(vuoto);
      }
      lista.forEach((p) => {
        const li = document.createElement("li");
        const usa = bottone("", "salvato-nome");
        const nome = document.createElement("span");
        nome.textContent = p.nome;
        usa.appendChild(nome);
        if (p.indirizzo) {
          const ind = document.createElement("span");
          ind.className = "vicino";
          ind.textContent = p.indirizzo;
          usa.appendChild(ind);
        }
        usa.addEventListener("click", () => { aperto[tipo] = false; opzioni.usa(tipo, p.punto, p.nome); });
        const togli = bottone("×", "salvato-togli");
        togli.setAttribute("aria-label", `Togli ${p.nome}`);
        togli.addEventListener("click", async () => {
          try { await Archivio.preferiti.togli(p.id); } catch { errore(); }
          aggiorna();
        });
        li.append(usa, togli);
        menu.appendChild(li);
      });
      zona.appendChild(menu);
    }

    // 2. "+ Salva questo indirizzo": sempre visibile sotto la barra di ricerca.
    const punto = opzioni.puntoAttuale(tipo);
    const gia = punto && lista.find((p) => stessoPunto(p.punto, punto));
    if (inScrittura[tipo] && punto && !gia) {
      zona.appendChild(moduloNome(tipo, punto));
      return;
    }
    inScrittura[tipo] = false;
    const salva = bottone("+ Salva", "link-salvati");
    salva.addEventListener("click", () => {
      if (!punto) {
        // Nessun indirizzo ancora: spieghiamo cosa fare.
        const quale = tipo === "partenza" ? "la partenza" : "l'arrivo";
        mostraAiuto(zona, `Prima scegli ${quale}: scrivi la via o fai clic sulla mappa.`);
        document.getElementById(tipo).focus();
        return;
      }
      if (gia) {
        mostraAiuto(zona, `È già tra gli indirizzi salvati: "${gia.nome}".`);
        return;
      }
      inScrittura[tipo] = true;
      disegnaTipo(tipo);
      zona.querySelector("input").focus();
    });
    riga.appendChild(salva);
  }

  // Un aiuto breve, proprio sotto il pulsante, che sparisce da solo.
  function mostraAiuto(zona, testo) {
    let aiuto = zona.querySelector(".aiuto");
    if (!aiuto) {
      aiuto = document.createElement("p");
      aiuto.className = "aiuto vicino";
      aiuto.setAttribute("role", "status");
      zona.appendChild(aiuto);
    }
    aiuto.textContent = testo;
    clearTimeout(aiuto.timer);
    aiuto.timer = setTimeout(() => aiuto.remove(), 6000);
  }

  // Campo per scrivere il nome, con "Salva" e "Annulla".
  function moduloNome(tipo, punto) {
    const box = document.createElement("div");
    box.className = "nome-preferito";

    const campo = document.createElement("input");
    campo.type = "text";
    campo.placeholder = "Nome, per esempio Casa";
    campo.maxLength = 20;
    campo.setAttribute("aria-label", "Nome del preferito");

    const ok = bottone("Salva", "pulsante secondario");
    const annulla = bottone("Annulla", "pulsante secondario");

    function chiudi() {
      inScrittura[tipo] = false;
      aggiorna();
    }
    async function conferma() {
      const nome = campo.value.trim();
      if (!nome) { campo.focus(); return; }
      try {
        // Un nome già usato viene sostituito.
        for (const p of leggi().filter((p) => p.nome.toLowerCase() === nome.toLowerCase())) {
          await Archivio.preferiti.togli(p.id);
        }
        // L'indirizzo scritto nel campo ("Via dei Partigiani 5"), per i suggerimenti.
        const indirizzo = opzioni.indirizzoAttuale ? opzioni.indirizzoAttuale(tipo) : null;
        await Archivio.preferiti.aggiungi({ nome, punto, indirizzo });
      } catch {
        errore();
        return;
      }
      inScrittura[tipo] = false;
      opzioni.usa(tipo, punto, nome); // il campo mostra il nome, per esempio "Casa"
      aggiorna();
    }

    ok.addEventListener("click", conferma);
    annulla.addEventListener("click", chiudi);
    campo.addEventListener("keydown", (e) => {
      if (e.key === "Enter") { e.preventDefault(); conferma(); }
      if (e.key === "Escape") { e.preventDefault(); chiudi(); }
    });

    const pulsanti = document.createElement("div");
    pulsanti.className = "riga";
    pulsanti.append(ok, annulla);
    box.append(campo, pulsanti);
    return box;
  }

  // opzioni: { puntoAttuale(tipo), indirizzoAttuale(tipo), usa(tipo, punto, nome), avvisa(testo, errore) }
  function avvia(o) {
    opzioni = o;
    aggiorna();
  }

  return { avvia, aggiorna };
})();
