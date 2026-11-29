// Dictado: reconocimiento de voz del navegador + pulido de puntuación con IA en el servidor.

const $ = (sel) => document.querySelector(sel);
const ui = {
  doc: $("#documento"),
  editor: $("#editor"),
  estado: $("#estado"),
  contador: $("#contador"),
  aviso: $("#aviso"),
  mic: $("#btn-mic"),
  micTexto: $("#mic-texto"),
  idioma: $("#idioma"),
  conducir: $("#btn-conducir"),
  editar: $("#btn-editar"),
  deshacer: $("#btn-deshacer"),
  leer: $("#btn-leer"),
  revisar: $("#btn-revisar"),
  copiar: $("#btn-copiar"),
  descargar: $("#btn-descargar"),
  limpiar: $("#btn-limpiar"),
};

// ---------- Almacenamiento local (sólo comodidad; puede fallar en modo privado) ----------
const almacen = {
  leer(clave, porDefecto) {
    try { const v = localStorage.getItem(clave); return v === null ? porDefecto : JSON.parse(v); }
    catch { return porDefecto; }
  },
  guardar(clave, valor) {
    try { localStorage.setItem(clave, JSON.stringify(valor)); } catch { /* sin almacenamiento */ }
  },
};

// ---------- Estado ----------
// El documento se divide en:
//  - fijo:      texto ya pulido y definitivo.
//  - ventana:   los últimos fragmentos hablados (crudos), que la IA vuelve a puntuar juntos
//               cada vez que llega uno nuevo, para que las frases partidas por pausas queden bien.
//  - pulidoVentana: la versión pulida actual de esa ventana.
//  - provisional:   lo que el reconocedor está oyendo en este instante (aún no confirmado).
const estado = {
  fijo: almacen.leer("dictado.doc", ""),
  ventana: [],
  pulidoVentana: "",
  cubiertos: 0, // cuántos fragmentos de la ventana están incluidos en pulidoVentana
  provisional: "",
  streaming: null, // { texto, cubre } mientras llega una respuesta
  historial: [],
  modo: almacen.leer("dictado.modo", "fiel"),
  idioma: almacen.leer("dictado.idioma", "es-MX"),
  conducir: almacen.leer("dictado.conducir", false),
  codigo: almacen.leer("dictado.codigo", ""),
  escuchando: false,
  editando: false,
  hablando: false,
};

// ---------- Utilidades de texto ----------
function unir(a, b) {
  if (!a) return b.replace(/^\s+/, "");
  if (!b) return a;
  if (/^\s*\n/.test(b)) return a.replace(/[ \t]+$/, "") + b.replace(/^[ \t]+/, "");
  if (/^[,.;:!?…)\]»”]/.test(b) || /\s$/.test(a)) return a + b;
  return a + " " + b.replace(/^\s+/, "");
}

const textoCompleto = () => unir(estado.fijo, estado.pulidoVentana).trim();

function contarPalabras(t) {
  const m = t.match(/[\p{L}\p{N}]+(?:['’-][\p{L}\p{N}]+)*/gu);
  return m ? m.length : 0;
}

function ultimoParrafo(t) {
  const partes = t.split(/\n\s*\n/).map((p) => p.trim()).filter(Boolean);
  return partes.at(-1) || "";
}

// ---------- Interfaz ----------
function span(clase, texto) {
  const s = document.createElement("span");
  s.className = clase;
  s.textContent = texto;
  return s;
}

function pintar() {
  if (estado.editando) return;
  let pulido = estado.pulidoVentana;
  let desde = estado.cubiertos;
  // Mientras llega la nueva versión, la mostramos en cuanto alcanza a la anterior.
  if (estado.streaming && estado.streaming.texto.length >= pulido.length) {
    pulido = estado.streaming.texto;
    desde = estado.streaming.cubre;
  }
  const crudo = estado.ventana.slice(desde).join(" ");

  let acumulado = estado.fijo;
  const nodos = [document.createTextNode(estado.fijo)];
  if (pulido) {
    const unido = unir(acumulado, pulido);
    nodos.push(span("vivo", unido.slice(acumulado.length)));
    acumulado = unido;
  }
  if (crudo) {
    const unido = unir(acumulado, crudo);
    nodos.push(span("crudo", unido.slice(acumulado.length)));
    acumulado = unido;
  }
  if (estado.provisional) {
    const unido = unir(acumulado, estado.provisional);
    nodos.push(span("provisional", unido.slice(acumulado.length)));
  }
  if (!acumulado && !estado.provisional) ui.doc.replaceChildren();
  else ui.doc.replaceChildren(...nodos);
  ui.doc.scrollTop = ui.doc.scrollHeight;

  ui.contador.textContent = `${contarPalabras(textoCompleto())} palabras`;
  ui.deshacer.disabled = estado.historial.length === 0;
}

function ponerEstado(texto) { ui.estado.textContent = texto; }

let temporizadorAviso;
function avisar(texto, ms = 6000) {
  ui.aviso.textContent = texto;
  ui.aviso.hidden = false;
  clearTimeout(temporizadorAviso);
  if (ms) temporizadorAviso = setTimeout(() => { ui.aviso.hidden = true; }, ms);
}

let temporizadorGuardar;
function guardarDocumento() {
  clearTimeout(temporizadorGuardar);
  temporizadorGuardar = setTimeout(() => almacen.guardar("dictado.doc", textoCompleto()), 400);
}

function instantanea() {
  estado.historial.push(textoCompleto());
  if (estado.historial.length > 50) estado.historial.shift();
}

// Pitido corto para confirmar acciones sin mirar la pantalla.
let audioCtx;
function pitido(frecuencia = 880, duracion = 0.09) {
  try {
    audioCtx ||= new (window.AudioContext || window.webkitAudioContext)();
    const osc = audioCtx.createOscillator();
    const gan = audioCtx.createGain();
    osc.frequency.value = frecuencia;
    gan.gain.setValueAtTime(0.12, audioCtx.currentTime);
    gan.gain.exponentialRampToValueAtTime(0.0001, audioCtx.currentTime + duracion);
    osc.connect(gan).connect(audioCtx.destination);
    osc.start();
    osc.stop(audioCtx.currentTime + duracion);
  } catch { /* sin audio */ }
}

// ---------- Llamadas al servidor ----------
async function pedir(ruta, cuerpo, alRecibir, signal) {
  const cabeceras = { "Content-Type": "application/json" };
  if (estado.codigo) cabeceras["X-App-Token"] = estado.codigo;
  const res = await fetch(ruta, { method: "POST", headers: cabeceras, body: JSON.stringify(cuerpo), signal });
  if (!res.ok) {
    let mensaje = `Error ${res.status}`;
    try { mensaje = (await res.json()).error || mensaje; } catch { /* sin cuerpo */ }
    if (res.status === 401) {
      estado.codigo = "";
      almacen.guardar("dictado.codigo", "");
    }
    throw new Error(mensaje);
  }
  const lector = res.body.getReader();
  const decod = new TextDecoder();
  let texto = "";
  for (;;) {
    const { value, done } = await lector.read();
    if (done) break;
    texto += decod.decode(value, { stream: true });
    if (!texto.includes("\u0000")) alRecibir(texto);
  }
  texto += decod.decode();
  if (texto.includes("\u0000REFUSAL")) throw new Error("La IA no procesó este tramo.");
  if (!texto.trim()) throw new Error("La IA devolvió una respuesta vacía.");
  return texto;
}

// ---------- Cola de pulido ----------
let enCurso = null; // AbortController de la petición activa
let repetir = false;

function programarPulido() {
  if (enCurso) { repetir = true; return; }
  pulirVentana();
}

async function pulirVentana() {
  if (!estado.ventana.length) return;
  const cubre = estado.ventana.length;
  const dictado = estado.ventana.join(" ");
  const control = new AbortController();
  enCurso = control;
  repetir = false;
  estado.streaming = { texto: "", cubre };
  ponerEstado("Puliendo…");

  try {
    const texto = await pedir(
      "/api/pulir",
      { modo: estado.modo, contexto: estado.fijo, dictado },
      (parcial) => { if (estado.streaming) { estado.streaming.texto = parcial; pintar(); } },
      control.signal,
    );
    estado.pulidoVentana = texto.replace(/[ \t]+$/, "");
    estado.cubiertos = cubre;
  } catch (err) {
    if (control.signal.aborted) return;
    // Sin IA no se pierde nada: se fija el texto crudo tal cual.
    avisar(`${(err.message || "No se pudo pulir el texto").replace(/\.?$/, ".")} Ese tramo se guardó sin pulir.`);
    // Se conserva lo que ya estaba pulido y se añade en crudo sólo lo que faltaba.
    estado.pulidoVentana = unir(estado.pulidoVentana, estado.ventana.slice(estado.cubiertos).join(" "));
    estado.cubiertos = estado.ventana.length;
    fijarVentana(true);
  } finally {
    if (enCurso === control) {
      enCurso = null;
      estado.streaming = null;
    }
  }

  // Si mientras tanto no llegó nada nuevo y la idea está cerrada, se fija.
  if (estado.cubiertos === estado.ventana.length) fijarVentana();
  guardarDocumento();
  pintar();
  ponerEstado(estado.escuchando ? "Escuchando…" : "Listo");
  if (repetir || estado.cubiertos < estado.ventana.length) pulirVentana();
}

// La ventana se mueve al texto fijo cuando termina en una oración cerrada y es suficientemente larga,
// o cuando ya acumula muchos fragmentos (para que cada petición siga siendo rápida).
function fijarVentana(forzar = false) {
  const p = estado.pulidoVentana;
  const cerrada = /[.!?…:»”")]\s*$/.test(p);
  if (forzar || (p && cerrada && p.length >= 160) || estado.ventana.length >= 6) {
    if (estado.cubiertos < estado.ventana.length && !forzar) return;
    estado.fijo = unir(estado.fijo, p);
    estado.ventana = estado.ventana.slice(estado.cubiertos);
    estado.pulidoVentana = "";
    estado.cubiertos = 0;
  }
}

function cancelarPulido() {
  if (enCurso) enCurso.abort();
  enCurso = null;
  estado.streaming = null;
  repetir = false;
}

// Termina de pulir lo pendiente (al detener el dictado, antes de editar, revisar, copiar…).
async function vaciarVentana() {
  while (enCurso || estado.cubiertos < estado.ventana.length) {
    if (!enCurso) pulirVentana();
    await new Promise((r) => setTimeout(r, 120));
  }
  fijarVentana(true);
  pintar();
}

// ---------- Comandos de voz ----------
function normalizar(t) {
  return t.toLowerCase().normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/[^\p{L}\p{N} ]/gu, "").replace(/\s+/g, " ").trim();
}

const COMANDOS = [
  { re: /^(borra|borrar|borralo|borra eso|borra esto|borra lo ultimo|borrar lo ultimo|delete that)$/, accion: borrarUltimo },
  { re: /^(deshacer|deshaz|deshaz eso|undo)$/, accion: deshacer },
  { re: /^(leeme|lee|leer) (lo ultimo|el ultimo parrafo|lo que llevo)$/, accion: () => leerUltimo(true) },
  { re: /^(deten|detener|para|parar|pausa|pausar|termina|terminar) (el )?dictado$/, accion: () => detener() },
];

function esComando(texto) {
  const n = normalizar(texto);
  const c = COMANDOS.find((c) => c.re.test(n));
  if (!c) return false;
  pitido(660);
  c.accion();
  return true;
}

function borrarUltimo() {
  instantanea();
  if (estado.ventana.length) {
    cancelarPulido();
    estado.ventana.pop();
    estado.cubiertos = 0;
    estado.pulidoVentana = "";
    if (estado.ventana.length) pulirVentana();
  } else {
    // Quita la última oración del texto fijo.
    const t = estado.fijo.replace(/\s+$/, "");
    const cuerpo = t.slice(0, -1);
    const corte = Math.max(...[".", "!", "?", "…", "\n"].map((s) => cuerpo.lastIndexOf(s)));
    estado.fijo = corte >= 0 ? t.slice(0, corte + 1) : "";
  }
  ponerEstado("Borrado lo último");
  guardarDocumento();
  pintar();
}

function deshacer() {
  if (!estado.historial.length) return;
  cancelarPulido();
  estado.fijo = estado.historial.pop();
  estado.ventana = [];
  estado.pulidoVentana = "";
  estado.cubiertos = 0;
  guardarDocumento();
  pintar();
}

// ---------- Lectura en voz alta ----------
function leerUltimo(reanudar = false) {
  const texto = ultimoParrafo(textoCompleto());
  if (!texto || !("speechSynthesis" in window)) return;
  const seguirDespues = reanudar && estado.escuchando;
  // Se pausa el micrófono para no transcribir la propia lectura (importante con el altavoz del coche).
  if (seguirDespues) pausarReconocimiento();
  speechSynthesis.cancel();
  const voz = new SpeechSynthesisUtterance(texto);
  voz.lang = estado.idioma;
  voz.rate = 1.05;
  estado.hablando = true;
  voz.onend = voz.onerror = () => {
    estado.hablando = false;
    if (seguirDespues && estado.escuchando) iniciarReconocimiento();
  };
  speechSynthesis.speak(voz);
}

// ---------- Reconocimiento de voz ----------
const Reconocedor = window.SpeechRecognition || window.webkitSpeechRecognition;
// En Chrome para Android el modo continuo repite y acumula frases. Ahí se escucha
// una frase por sesión y se reinicia enseguida, que es la solución habitual.
const ES_ANDROID = /Android/i.test(navigator.userAgent);
let rec = null;
let ultimoFinal = { texto: "", t: 0 };

function crearReconocedor() {
  const r = new Reconocedor();
  r.lang = estado.idioma;
  r.continuous = !ES_ANDROID;
  r.interimResults = true;
  r.maxAlternatives = 1;

  r.onresult = (e) => {
    let provisional = "";
    for (let i = e.resultIndex; i < e.results.length; i++) {
      const res = e.results[i];
      const texto = res[0].transcript.trim();
      if (!texto) continue;
      if (res.isFinal) alFinal(texto);
      else provisional += (provisional ? " " : "") + texto;
    }
    estado.provisional = provisional;
    pintar();
  };

  r.onerror = (e) => {
    if (e.error === "not-allowed" || e.error === "service-not-allowed") {
      avisar("No hay permiso para usar el micrófono. Actívalo en la configuración del navegador.", 0);
      detener(false);
    } else if (e.error === "network") {
      avisar("El reconocimiento de voz del navegador necesita conexión a internet.");
    } else if (e.error === "audio-capture") {
      avisar("No se encontró ningún micrófono.", 0);
      detener(false);
    }
    // "no-speech" y "aborted" son normales: el reconocedor se reinicia solo.
  };

  // Los navegadores cortan el reconocimiento tras silencios; si seguimos dictando, se reanuda.
  r.onend = () => {
    estado.provisional = "";
    pintar();
    if (estado.escuchando && !estado.hablando) setTimeout(iniciarReconocimiento, ES_ANDROID ? 50 : 250);
  };
  return r;
}

function alFinal(texto) {
  // Algunos navegadores en Android repiten el mismo resultado final; se ignora el duplicado.
  const ahora = Date.now();
  if (texto === ultimoFinal.texto && ahora - ultimoFinal.t < 3000) return;
  ultimoFinal = { texto, t: ahora };
  if (esComando(texto)) return;
  estado.ventana.push(texto);
  programarPulido();
}

function iniciarReconocimiento() {
  if (!estado.escuchando || estado.hablando) return;
  try {
    rec = crearReconocedor();
    rec.start();
  } catch { /* ya estaba iniciado */ }
}

function pausarReconocimiento() {
  if (rec) { rec.onend = null; try { rec.abort(); } catch { /* nada */ } }
  rec = null;
  estado.provisional = "";
}

// Mantiene la pantalla encendida mientras se dicta.
let bloqueoPantalla = null;
async function mantenerPantalla(activar) {
  try {
    if (activar && "wakeLock" in navigator && document.visibilityState === "visible") {
      bloqueoPantalla = await navigator.wakeLock.request("screen");
    } else if (!activar && bloqueoPantalla) {
      await bloqueoPantalla.release();
      bloqueoPantalla = null;
    }
  } catch { /* no disponible */ }
}
document.addEventListener("visibilitychange", () => {
  if (estado.escuchando && document.visibilityState === "visible") mantenerPantalla(true);
});

async function empezar() {
  if (!Reconocedor) {
    avisar("Este navegador no tiene reconocimiento de voz. Usa Chrome, Edge o Safari (iPhone/Mac).", 0);
    return;
  }
  if (estado.editando) terminarEdicion();
  if (!(await asegurarCodigo())) return;
  estado.escuchando = true;
  ui.mic.setAttribute("aria-pressed", "true");
  ui.mic.setAttribute("aria-label", "Detener dictado");
  ui.micTexto.textContent = "Detener";
  ponerEstado("Escuchando…");
  pitido(880);
  mantenerPantalla(true);
  iniciarReconocimiento();
}

async function detener(conSonido = true) {
  estado.escuchando = false;
  pausarReconocimiento();
  ui.mic.setAttribute("aria-pressed", "false");
  ui.mic.setAttribute("aria-label", "Empezar a dictar");
  ui.micTexto.textContent = "Dictar";
  if (conSonido) pitido(520);
  mantenerPantalla(false);
  pintar();
  ponerEstado("Terminando de pulir…");
  await vaciarVentana();
  ponerEstado("Listo");
  guardarDocumento();
}

// ---------- Código de acceso (si el servidor lo exige) ----------
let configServidor = null;
async function asegurarCodigo() {
  if (!configServidor) {
    try { configServidor = await (await fetch("/api/config")).json(); } catch { configServidor = {}; }
  }
  if (!configServidor.requiereCodigo || estado.codigo) return true;
  const codigo = prompt("Este servidor pide un código de acceso:");
  if (!codigo) return false;
  estado.codigo = codigo.trim();
  almacen.guardar("dictado.codigo", estado.codigo);
  return true;
}

// ---------- Edición manual ----------
async function empezarEdicion() {
  if (estado.escuchando) await detener();
  else await vaciarVentana();
  instantanea();
  estado.editando = true;
  ui.editor.value = estado.fijo;
  ui.doc.hidden = true;
  ui.editor.hidden = false;
  ui.editar.textContent = "Listo";
  ui.editor.focus();
}

function terminarEdicion() {
  estado.fijo = ui.editor.value;
  estado.editando = false;
  ui.editor.hidden = true;
  ui.doc.hidden = false;
  ui.editar.textContent = "Editar";
  guardarDocumento();
  pintar();
}

// ---------- Revisión final de todo el documento ----------
async function revisar() {
  if (estado.escuchando) await detener();
  else await vaciarVentana();
  if (estado.editando) terminarEdicion();
  const texto = estado.fijo.trim();
  if (!texto) return;
  if (!(await asegurarCodigo())) return;
  instantanea();
  ui.revisar.disabled = true;
  ponerEstado("Revisando el documento completo…");
  try {
    const revisado = await pedir("/api/revisar", { modo: estado.modo, texto }, (parcial) => {
      ui.doc.replaceChildren(span("vivo", parcial));
    });
    estado.fijo = revisado.trim();
    ponerEstado("Documento revisado. Usa «Deshacer» si prefieres la versión anterior.");
  } catch (err) {
    estado.historial.pop();
    avisar(err.message || "No se pudo revisar el documento.");
    ponerEstado("Listo");
  } finally {
    ui.revisar.disabled = false;
    guardarDocumento();
    pintar();
  }
}

// ---------- Exportar ----------
async function copiar() {
  await vaciarVentana();
  try {
    await navigator.clipboard.writeText(textoCompleto());
    ponerEstado("Texto copiado");
  } catch {
    avisar("No se pudo copiar automáticamente; usa «Editar» y copia a mano.");
  }
}

async function descargar() {
  await vaciarVentana();
  const texto = textoCompleto();
  if (!texto) return;
  const fecha = new Date().toISOString().slice(0, 16).replace("T", "_").replace(":", "-");
  const nombre = `dictado_${fecha}.txt`;
  const archivo = new File([texto], nombre, { type: "text/plain" });
  if (navigator.canShare?.({ files: [archivo] })) {
    try { await navigator.share({ files: [archivo], title: "Dictado" }); return; } catch { /* cancelado */ }
  }
  const a = document.createElement("a");
  a.href = URL.createObjectURL(archivo);
  a.download = nombre;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}

async function nuevo() {
  if (textoCompleto() && !confirm("¿Empezar un documento nuevo? Podrás recuperarlo con «Deshacer».")) return;
  if (estado.escuchando) await detener(false);
  cancelarPulido();
  instantanea();
  Object.assign(estado, { fijo: "", ventana: [], pulidoVentana: "", cubiertos: 0, provisional: "" });
  guardarDocumento();
  pintar();
}

// ---------- Ajustes ----------
function aplicarModo(modo) {
  estado.modo = modo;
  almacen.guardar("dictado.modo", modo);
  document.querySelectorAll("[data-modo]").forEach((b) => b.setAttribute("aria-checked", String(b.dataset.modo === modo)));
}

function aplicarConducir(activo) {
  estado.conducir = activo;
  almacen.guardar("dictado.conducir", activo);
  document.body.classList.toggle("conducir", activo);
  ui.conducir.setAttribute("aria-pressed", String(activo));
}

document.querySelectorAll("[data-modo]").forEach((b) => b.addEventListener("click", () => aplicarModo(b.dataset.modo)));
ui.idioma.value = estado.idioma;
ui.idioma.addEventListener("change", () => {
  estado.idioma = ui.idioma.value;
  almacen.guardar("dictado.idioma", estado.idioma);
  if (estado.escuchando) { pausarReconocimiento(); iniciarReconocimiento(); }
});
ui.conducir.addEventListener("click", () => aplicarConducir(!estado.conducir));
ui.mic.addEventListener("click", () => (estado.escuchando ? detener() : empezar()));
ui.editar.addEventListener("click", () => (estado.editando ? terminarEdicion() : empezarEdicion()));
ui.deshacer.addEventListener("click", deshacer);
ui.leer.addEventListener("click", () => leerUltimo(true));
ui.revisar.addEventListener("click", revisar);
ui.copiar.addEventListener("click", copiar);
ui.descargar.addEventListener("click", descargar);
ui.limpiar.addEventListener("click", nuevo);

// Atajo de teclado: Ctrl/Cmd + Shift + D inicia o detiene el dictado.
document.addEventListener("keydown", (e) => {
  if ((e.ctrlKey || e.metaKey) && e.shiftKey && e.key.toLowerCase() === "d") {
    e.preventDefault();
    estado.escuchando ? detener() : empezar();
  }
});

aplicarModo(estado.modo);
aplicarConducir(estado.conducir);
pintar();
if (!Reconocedor) avisar("Este navegador no tiene reconocimiento de voz. Usa Chrome, Edge o Safari.", 0);
