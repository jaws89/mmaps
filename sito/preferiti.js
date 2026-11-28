// MMaps – luoghi preferiti (Casa, Ufficio, …) per partenza e arrivo.
// Per ora si salvano in questo browser. Nella fase 4 andranno nel database.
//
// Ordine di lettura sotto ogni campo:
//   1. i preferiti (Casa, Ufficio…)
//   2. "+ Salva questo indirizzo", solo dopo aver scelto un punto nuovo.

const Preferiti = (() => {
  const CHIAVE = "mmaps-preferiti";
  const TIPI = ["partenza", "arrivo"];
  let opzioni = null;
  const inScrittura = { partenza: false, arrivo: false };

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

    // 1. I preferiti
    if (lista.length) {
      const riga = document.createElement("div");
      riga.className = "chips";
      lista.forEach((p, i) => {
        const gruppo = document.createElement("div");
        gruppo.className = "chip";

        const usa = bottone(p.nome, "chip-nome");
        usa.addEventListener("click", () => opzioni.usa(tipo, p.punto, p.nome));

        const togli = bottone("×", "chip-togli");
        togli.setAttribute("aria-label", `Togli ${p.nome}`);
        togli.title = `Togli ${p.nome}`;
        togli.addEventListener("click", () => {
          const nuova = leggi();
          nuova.splice(i, 1);
          scrivi(nuova);
          aggiorna();
        });

        gruppo.append(usa, togli);
        riga.appendChild(gruppo);
      });
      zona.appendChild(riga);
    }

    // 2. "Salva", solo se c'è un punto e non è già un preferito
    const punto = opzioni.puntoAttuale(tipo);
    if (!punto || lista.some((p) => stessoPunto(p.punto, punto))) {
      inScrittura[tipo] = false;
      return;
    }
    if (inScrittura[tipo]) {
      zona.appendChild(moduloNome(tipo, punto));
    } else {
      const salva = bottone("+ Salva questo indirizzo", "salva-indirizzo");
      salva.addEventListener("click", () => {
        inScrittura[tipo] = true;
        disegnaTipo(tipo);
        zona.querySelector("input").focus();
      });
      zona.appendChild(salva);
    }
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
    function conferma() {
      const nome = campo.value.trim();
      if (!nome) { campo.focus(); return; }
      const lista = leggi().filter((p) => p.nome.toLowerCase() !== nome.toLowerCase());
      lista.push({ nome, punto });
      scrivi(lista);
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

  // opzioni: { puntoAttuale(tipo), usa(tipo, punto, nome) }
  function avvia(o) {
    opzioni = o;
    aggiorna();
  }

  return { avvia, aggiorna };
})();
