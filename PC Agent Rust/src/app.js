'use strict';

// PC Steuerung – Dashboard (Phase 4)
// Alle schreibenden Aufrufe tragen den CSRF-Header: localhost verlangt keinen
// Login, deshalb muss der Agent fremde POSTs ablehnen können.
//
// Phase 3: Live-Updates per SSE (`/events/stream`), Geräteliste im Browser
// (localStorage, fremde Agenten brauchen `PC_AGENT_CORS`) und Rollen
// (`admin` darf schalten, `viewer` sieht nur zu).
// Phase 4: Routinen (`/routines`, Uhrzeit oder Knopf) und ein eigener
// Bestätigungsdialog statt `window.confirm()`.

const CSRF_HEADER = 'X-PC-Steuerung';
const POLL_MS = 2000;
const SLOW_MS = 5000;
const LIVE_TIMEOUT_MS = 8000;
// Systemwerte und Warnungen werden nur im jeweiligen Tab abgefragt (Regel D1).
const SENSORS_MS = 5000;
const WARNINGS_MS = 30000;
const WARN_RULES_MAX = 20;
// Grenze aus `warnings::DURATION_MAX_S` im Agenten (validiert mit 422).
const WARN_DURATION_MAX_S = 3600;
// Wake & Auto-Login (ADR-002): der Agent verlangt diese Kopfzeile, weil das
// Windows-Kennwort im Klartext ueber die Leitung geht. Ohne sie antwortet er 403.
const AUTOLOGON_ALLOW_HEADER = 'X-Allow-Insecure-Autologon';
// Plugins (Phasen B1/B2): Ausgabe nur bei offener Detailansicht. Live per SSE
// (`plugin-output`), der 3-s-Takt ist nur Fallback, falls SSE nicht verfügbar ist.
const PLUGIN_OUTPUT_MS = 3000;
const PLUGIN_OUTPUT_LINES = 40;
// Apps & Autostart fuer die Kill-Liste der Spiel-Optimierung: Takt 5 s,
// nur solange die Spiel-Optimierung (Detailansicht) offen ist.
const APPS_MS = 5000;
// Routinen (Phase E): 1-3 Schritte, Wartezeit vor einem Schritt hoechstens 300 s.
const ROUTINE_MAX_STEPS = 3;
const ROUTINE_WAIT_MAX = 300;
const DEVICES_KEY = 'pcDevices';
const ACTIVE_DEVICE_KEY = 'pcActiveDevice';
// Log/Verlauf (Phase W2): Aufbewahrung der Logdatei-Zeilen und Filter-Chips.
const LOG_LINES_KEY = 'pcLogLines';
const LOG_LINES_CHOICES = [200, 500, 1000];
const LOG_LINES_DEFAULT = 200;

const $ = (id) => document.getElementById(id);
const PLANS = { high: 'Höchstleistung', balanced: 'Ausbalanciert', saver: 'Energiesparen' };

const state = {
  base: location.origin,
  role: 'admin',
  live: false,
  status: null,
  events: [],
  games: [],
  scannedAt: null,
  plugin: null,
  plugins: [],
  pairing: null,
  // Login per QR-Code: `required` kommt aus GET /setup-status (keine Zugangsdaten).
  setupRequired: false,
  phoneLoginBusy: false,
  connected: false,
  pendingTotal: null,
  timerDraft: { h: 1, m: 0, s: 0 },
  selectedGame: '',
  gameSignature: '',
  timerSignature: '',
  busy: false,
  ticks: 0,
  // Energieplaene: null = noch nicht geladen, Liste kommt von /power-plans.
  powerPlans: null,
  plansLoading: false,
  plansUnsupported: false,
  metrics: null,
  cpuHistory: [],
  ramHistory: [],
  devices: [],
  deviceStatus: {},
  users: [],
  usersPrimary: null,
  corsOrigins: [],
  slowTicks: 0,
  routines: [],
  routineSignature: '',
  // Tab-gebundene Daten (Phase A2/C): nur abfragen, solange der Tab offen ist.
  activeTab: 'overview',
  sensors: null,
  sensorsAt: 0,
  sensorsError: '',
  sensorsSignature: '',
  // Wie oft hintereinander ein Sensor `null` lieferte (erste Messung ist normal).
  sensorNulls: { cpu: 0, ram: 0, gpu: 0, net: 0 },
  warnings: null,
  warningsError: '',
  warningsSignature: '',
  // Plugins (Phasen B1/B2/B4): Raster und die eine offene Detailansicht.
  // `pluginDetail` = null | { kind: 'plugin', id } | { kind: 'game' }.
  pluginDetail: null,
  pluginTileSignature: '',
  pluginDetailActionsSignature: '',
  pluginOutput: '',
  pluginOutputError: '',
  pluginSettings: null,
  pluginSettingsValues: {},
  pluginSettingsError: '',
  gameConfig: null,
  gameConfigError: '',
  gameDetailSignature: '',
  // Phase W3: Rueckmeldung im Abschnitt „Eigene Suchordner“ (leer = Standardtext)
  // und ob sie als Fehler (Ablehnung) statt als Hinweis gilt.
  scanPathHint: '',
  scanPathError: false,
  // Routinen (Phase E): Schritte des Formulars (Rohtexte, geprueft beim Speichern),
  // aufgeklappter Verlauf und die Vorlagen aus /routine-templates.
  routineSteps: [],
  routineTemplates: [],
  routineTemplatesLoaded: false,
  expandedRoutine: '',
  // Wake & Auto-Login (ADR-002): Registry-Status, nur bei offenem Tab gelesen.
  autoLogon: null,
  autoLogonError: '',
  autoLogonSignature: '',
  autoLogonHint: '',
  autoLogonHintError: false,
  autoLogonSetupMessage: '',
  autoLogonSetupError: false,
  autoLogonSetupBusy: false,
  // Apps & Autostart fuer die Kill-Liste (nur offene Spiel-Optimierung).
  appsRunning: [],
  appsAutostart: [],
  appsScannedAt: '',
  appsLoaded: false,
  appsError: '',
  gameAppsSignature: '',
  appsQuery: '',
  // Log/Verlauf (Phase W2): Filter-Chip und Suchtext der Ereignisliste.
  logFilter: 'all',
  logQuery: '',
};

// Login-QR (Payload-Version 2): Object-URLs der angezeigten SVG-Bilder. Sie
// werden beim Ausblenden/Tabwechsel freigegeben, damit das Passwort nicht im
// DOM zurueckbleibt; gespeichert oder geloggt wird es nie.
let phoneQrUrl = '';
let setupLoginQrUrl = '';

/* Blau folgt dem System. Weiß und Schwarz nutzen die bisherigen Speicherschlüssel. */

const THEME_KEY = 'pcTheme';
const THEME_ORDER = ['system', 'light', 'dark'];
let themeTransition;

function currentTheme() {
  const stored = localStorage.getItem(THEME_KEY);
  return THEME_ORDER.includes(stored) ? stored : 'system';
}

function applyTheme() {
  const choice = currentTheme();
  const prefersLight = window.matchMedia
    ? window.matchMedia('(prefers-color-scheme: light)').matches
    : false;
  const light = choice === 'light' || (choice === 'system' && prefersLight);
  document.documentElement.dataset.theme = light ? 'light' : 'dark';
  document.documentElement.classList.toggle('neutral', choice !== 'system');
  const picker = $('themeColor');
  const color = localStorage.getItem('pcColor');
  const custom = choice === 'system' && /^#[0-9a-f]{6}$/i.test(color)
    && color.toLowerCase() !== picker.defaultValue;
  $('palette').hidden = choice !== 'system';
  picker.value = custom ? color : picker.defaultValue;
  $('resetColor').disabled = !custom;
  document.documentElement.style.setProperty('--chosen', custom ? color : '');
  document.documentElement.classList.toggle('custom', custom);
  const selected = $('themeOptions').querySelector(`input[value="${choice}"]`);
  selected.checked = true;
  $('themePill').textContent = selected.labels[0].querySelector('.theme-name').textContent;
  $('palette').querySelectorAll('[data-color]').forEach(button => {
    button.setAttribute('aria-pressed', button.dataset.color === picker.value);
  });
}

function cycleTheme() {
  const next = THEME_ORDER[(THEME_ORDER.indexOf(currentTheme()) + 1) % THEME_ORDER.length];
  setTheme(next);
}

function setTheme(choice) {
  localStorage.setItem(THEME_KEY, choice);
  themeTransition?.skipTransition();
  themeTransition = undefined;
  if (!document.startViewTransition || !window.matchMedia?.('(prefers-reduced-motion: no-preference)').matches) {
    applyTheme();
    return;
  }
  const transition = document.startViewTransition(() => {
    if (themeTransition === transition) applyTheme();
  });
  themeTransition = transition;
}

/* ---------------- Hilfen ---------------- */

function esc(value) {
  return String(value).replace(/[&<>"']/g, (c) => (
    { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]
  ));
}

function fmtTime(seconds) {
  const s = Math.max(0, Math.round(seconds));
  if (s < 60) return s + ' s';
  const m = Math.floor(s / 60);
  if (m < 60) return m + ' min ' + (s % 60) + ' s';
  return Math.floor(m / 60) + ' h ' + (m % 60) + ' min';
}

function fmtUptime(seconds) {
  const s = Math.max(0, Math.round(seconds));
  if (s < 60) return s + ' s';
  const m = Math.floor(s / 60);
  if (m < 60) return m + ' min';
  return Math.floor(m / 60) + ' h ' + (m % 60) + ' min';
}

/* ---------------- API ---------------- */

// Basis-Adresse: eigener Agent oder ein Eintrag aus der Geräteliste.
function apiUrl(path) {
  return state.base.replace(/\/+$/, '') + path;
}

function normalizeBase(value) {
  let text = String(value || '').trim().replace(/\/+$/, '');
  if (!text) return '';
  if (!/^https?:\/\//i.test(text)) text = 'http://' + text;
  return text;
}

function isOwnOrigin() {
  return state.base === location.origin;
}

async function api(path, options) {
  const opts = options || {};
  const method = opts.method || 'GET';
  const headers = { Accept: 'application/json' };
  if (method !== 'GET') headers[CSRF_HEADER] = '1';
  if (opts.body !== undefined) headers['Content-Type'] = 'application/json';
  // Zusatz-Kopfzeilen (z. B. X-Allow-Insecure-Autologon) ueberschreiben nichts.
  if (opts.headers) Object.assign(headers, opts.headers);

  const response = await fetch(apiUrl(path), {
    method,
    headers,
    body: opts.body,
    cache: 'no-store',
    // Fremde Agenten: Basic-Auth-Anmeldung des Browsers mitschicken (CORS).
    credentials: isOwnOrigin() ? 'same-origin' : 'include',
  });

  if (!response.ok) {
    let detail = 'HTTP ' + response.status;
    try {
      const data = await response.json();
      if (data && data.detail) detail = data.detail;
    } catch (ignored) {
      // kein JSON (z. B. 404-Text) – Statuscode reicht
    }
    const error = new Error(detail);
    error.status = response.status;
    throw error;
  }

  const type = response.headers.get('content-type') || '';
  return type.indexOf('application/json') >= 0 ? response.json() : response.text();
}

/* ---------------- Rolle ---------------- */

function canWrite() {
  return state.role !== 'viewer';
}

function guardWrite() {
  if (canWrite()) return true;
  showBanner('Nur Lesezugriff: die Rolle „viewer“ darf nichts schalten.', 'warn');
  return false;
}

/* ---------------- Hinweis- und Fehlerleiste ---------------- */

function showBanner(message, kind) {
  const banner = $('banner');
  banner.textContent = message;
  banner.className = 'banner' + (kind === 'warn' ? ' warn' : (kind === 'ok' ? ' ok' : ''));
  banner.hidden = false;
}

function clearBanner() {
  const banner = $('banner');
  banner.hidden = true;
  banner.textContent = '';
}

/* ---------------- Bestätigungsdialog ---------------- */

/// Ersetzt `window.confirm()`: eigenes `<dialog>` mit Fokus, ESC und klaren
/// Knöpfen. Liefert ein Promise<boolean> (true = bestätigt).
function askConfirm(options) {
  const opts = options || {};
  const text = opts.text || 'Fortfahren?';
  const dialog = $('dialog');
  if (!dialog || typeof dialog.showModal !== 'function') {
    return Promise.resolve(window.confirm(text));
  }
  if (dialog.open) dialog.close();
  $('dlgTitle').textContent = opts.title || 'Bestätigen';
  $('dlgText').textContent = text;
  const ok = $('dlgOk');
  ok.textContent = opts.ok || 'OK';
  ok.className = opts.danger ? 'stop' : 'go';
  $('dlgCancel').textContent = opts.cancel || 'Abbrechen';
  dialog.returnValue = '';
  return new Promise((resolve) => {
    dialog.onclose = () => resolve(dialog.returnValue === 'ok');
    dialog.showModal();
  });
}

function connectionError(error) {
  if (error && error.status === 401) {
    return 'Keine Verbindung: Anmeldung fehlt (401). Bitte Benutzername und Passwort eingeben.';
  }
  if (error && error.status === 403) {
    return 'Zugriff verweigert (403): ' + (error.message || 'unbekannt');
  }
  return 'Keine Verbindung zum Agenten. Läuft er noch? (' +
    (error && error.message ? error.message : 'Netzwerkfehler') + ')';
}

/* ---------------- Einrichtung ---------------- */

let setupStep = 1;

function showSetup(step) {
  setupStep = step;
  if (step !== 3) hideSetupLoginQr();
  for (let i = 1; i <= 3; i++) {
    $('wiz' + i).hidden = i !== step;
    $('step' + i).className = i <= step ? 'on' : '';
  }
  $('btnSetupBack').hidden = step <= 1;
  $('btnSetupNext').textContent = step === 3 ? 'Fertig' : (step === 2 ? 'Einrichten' : 'Weiter');
  $('setupTitle').textContent = step === 3
    ? 'Mit dem Handy verbinden'
    : 'PC einrichten';
  $('setupMsg').textContent = '';
}

function failSetup(message) {
  $('setupMsg').textContent = message;
}

async function setupNext() {
  if (setupStep === 1) {
    const name = $('setupName').value.trim();
    if (!name) return failSetup('Bitte einen PC-Namen angeben.');
    if ($('setupWol').checked) {
      const mac = $('setupMac').value.trim();
      if (!/^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$/.test(mac)) {
        return failSetup('MAC-Adresse ungültig (Format AA:BB:CC:DD:EE:FF).');
      }
    }
    showSetup(2);
    return;
  }

  if (setupStep === 2) {
    const user = $('setupUser').value.trim();
    const pass = $('setupPass').value;
    const pass2 = $('setupPass2').value;
    if (!user) return failSetup('Bitte einen Benutzernamen angeben.');
    if (pass.length < 8) return failSetup('Das Passwort braucht mindestens 8 Zeichen.');
    if (pass !== pass2) return failSetup('Die Passwörter stimmen nicht überein.');

    $('btnSetupNext').disabled = true;
    try {
      await api('/device-setup', {
        method: 'POST',
        body: JSON.stringify({
          name: $('setupName').value.trim(),
          wol_enabled: $('setupWol').checked,
          mac: $('setupWol').checked ? $('setupMac').value.trim() : '',
        }),
      });
      await api('/setup', {
        method: 'POST',
        body: JSON.stringify({ auth_mode: 'basic', user: user, password: pass }),
      });
      await showQrStep();
    } catch (error) {
      failSetup(connectionError(error));
    } finally {
      $('btnSetupNext').disabled = false;
    }
    return;
  }

  window.location.reload();
}

async function showQrStep() {
  showSetup(3);
  try {
    const info = await api('/pairing-info');
    if (!info.ready) {
      $('setupAddress').textContent = info.message || 'Keine LAN-Adresse erkannt.';
      $('setupQr').hidden = true;
      return;
    }
    $('setupAddress').textContent = info.name + ' · http://' + info.host + ':' + info.port;
    $('setupQr').src = '/pairing-qr.svg?ts=' + Date.now();
    $('setupQr').hidden = false;
  } catch (error) {
    $('setupAddress').textContent = 'QR-Code konnte nicht geladen werden.';
  }
}

/* ---------------- Handy-Login per QR-Code ----------------
   Vertrag: POST /pairing-login-qr.svg mit {user, password} (beide optional)
   liefert direkt ein SVG (image/svg+xml, no-store). Der Agent kennt das
   Passwort nicht (nur PBKDF2-Hash), deshalb wird es hier nur fuer das Bild
   eingegeben. Die Antwort wird als Blob-URL angezeigt und nie gespeichert. */

function svgObjectUrl(svg) {
  if (typeof svg !== 'string' || svg.indexOf('<svg') < 0) {
    throw new Error('Der Agent hat kein gültiges SVG geliefert.');
  }
  return URL.createObjectURL(new Blob([svg], { type: 'image/svg+xml' }));
}

function releasePhoneQr() {
  if (phoneQrUrl) {
    URL.revokeObjectURL(phoneQrUrl);
    phoneQrUrl = '';
  }
  const img = $('phoneLoginQr');
  if (img) img.removeAttribute('src');
}

function hidePhoneQr(clearPassword) {
  releasePhoneQr();
  if ($('phoneLoginResult')) $('phoneLoginResult').hidden = true;
  if ($('phoneLoginError')) $('phoneLoginError').textContent = '';
  if (clearPassword) {
    const pass = $('phoneLoginPass');
    if (pass) pass.value = '';
  }
}

function releaseSetupLoginQr() {
  if (setupLoginQrUrl) {
    URL.revokeObjectURL(setupLoginQrUrl);
    setupLoginQrUrl = '';
  }
  const img = $('setupLoginQr');
  if (img) {
    img.removeAttribute('src');
    img.hidden = false;
  }
}

function hideSetupLoginQr() {
  releaseSetupLoginQr();
  if ($('setupLoginBox')) $('setupLoginBox').hidden = true;
  if ($('setupLoginHint')) $('setupLoginHint').textContent = '';
}

let phoneLoginSignature = '';

function phoneLoginHintText() {
  if (!canWrite()) {
    return 'Diese Sitzung hat nur Lesezugriff (Rolle viewer). Nur Admins können einen Login-QR-Code erzeugen.';
  }
  if (state.setupRequired) {
    return 'Ersteinrichtung: Es ist noch kein Passwort gesetzt. Solange keine Zugangsdaten eingerichtet sind, ist der Agent im LAN ohne Anmeldung erreichbar. Lass das Passwort leer – Benutzername optional – und scanne den QR-Code ohne Zugangsdaten.';
  }
  return 'Das Passwort nur für diesen QR-Code eingeben: Es wird nicht gespeichert und nicht geloggt. Beide Felder leer lassen = QR-Code ohne Zugangsdaten (nur Name, IP, Port und optional WoL-MAC).';
}

function applyPhoneLoginSetupState() {
  if (!$('phoneLoginPass')) return;
  $('phoneLoginHint').textContent = phoneLoginHintText();
  const pass = $('phoneLoginPass');
  pass.disabled = !canWrite() || !!state.setupRequired;
  if (state.setupRequired && pass.value) pass.value = '';
  $('phoneLoginUser').disabled = !canWrite();
  $('btnPhoneLoginQr').disabled = !canWrite() || !!state.phoneLoginBusy;
  $('btnSetupLoginQr').disabled = !canWrite();
}

function renderPhoneLogin() {
  if (!$('btnPhoneLoginQr')) return;
  const signature = canWrite() + '#' + !!state.setupRequired + '#' + !!state.phoneLoginBusy;
  if (signature === phoneLoginSignature) return;
  phoneLoginSignature = signature;
  applyPhoneLoginSetupState();
}

async function refreshSetupStatus() {
  try {
    const data = await api('/setup-status');
    state.setupRequired = !!(data && data.required);
  } catch (error) {
    // Alter Agent oder keine Verbindung: normale Eingabe erlauben.
  }
  phoneLoginSignature = '';
  renderPhoneLogin();
}

async function generatePhoneLoginQr() {
  if (!guardWrite() || state.phoneLoginBusy) return;
  const user = $('phoneLoginUser').value.trim();
  // Bei der Ersteinrichtung gibt es noch kein Passwort: QR ohne Passwort bauen.
  const password = state.setupRequired ? '' : $('phoneLoginPass').value;
  releasePhoneQr();
  $('phoneLoginResult').hidden = true;
  $('phoneLoginError').textContent = '';
  state.phoneLoginBusy = true;
  phoneLoginSignature = '';
  renderPhoneLogin();
  try {
    const svg = await api('/pairing-login-qr.svg', {
      method: 'POST',
      body: JSON.stringify({ user: user, password: password }),
    });
    phoneQrUrl = svgObjectUrl(svg);
    $('phoneLoginQr').src = phoneQrUrl;
    const target = (state.pairing && state.pairing.ready)
      ? state.pairing.name + ' · http://' + state.pairing.host + ':' + state.pairing.port
      : 'Dieser PC';
    const auth = (user || password)
      ? (user ? 'Benutzername „' + user + '“' : 'ohne Benutzername') +
        (password ? ' und Passwort' : ', ohne Passwort')
      : 'ohne Zugangsdaten (nur Name, IP, Port und ggf. WoL-MAC)';
    $('phoneLoginSummary').textContent = target + ' · ' + auth;
    $('phoneLoginResult').hidden = false;
    clearBanner();
  } catch (error) {
    releasePhoneQr();
    $('phoneLoginError').textContent = 'QR-Code konnte nicht erstellt werden: ' +
      ((error && error.message) || 'unbekannter Fehler');
  } finally {
    state.phoneLoginBusy = false;
    phoneLoginSignature = '';
    renderPhoneLogin();
  }
}

function openPhoneLogin() {
  selectTab('settings');
  const card = $('phoneLoginCard');
  if (card && card.scrollIntoView) card.scrollIntoView({ behavior: 'smooth', block: 'start' });
  const user = $('phoneLoginUser');
  if (user) {
    window.setTimeout(() => {
      try { user.focus({ preventScroll: true }); } catch (error) { user.focus(); }
    }, 0);
  }
}

async function showSetupLoginQr() {
  const user = $('setupUser').value.trim();
  const password = $('setupPass').value;
  hideSetupLoginQr();
  if (!user && !password) {
    $('setupLoginQr').hidden = true;
    $('setupLoginHint').textContent = 'Keine Zugangsdaten gefunden. Bitte im Schritt 2 Benutzername und Passwort festlegen.';
    $('setupLoginBox').hidden = false;
    return;
  }
  $('btnSetupLoginQr').disabled = true;
  try {
    const svg = await api('/pairing-login-qr.svg', {
      method: 'POST',
      body: JSON.stringify({ user: user, password: password }),
    });
    setupLoginQrUrl = svgObjectUrl(svg);
    $('setupLoginQr').hidden = false;
    $('setupLoginQr').src = setupLoginQrUrl;
    $('setupLoginHint').textContent = 'Enthält ' +
      (user ? 'den Benutzernamen „' + user + '“' : 'keinen Benutzernamen') +
      (password ? ' und das eben festgelegte Passwort.' : ' und kein Passwort.') +
      ' Das Passwort wird nur für dieses Bild verwendet und nicht gespeichert.';
    $('setupLoginBox').hidden = false;
  } catch (error) {
    releaseSetupLoginQr();
    $('setupLoginQr').hidden = true;
    $('setupLoginHint').textContent = 'Login-QR-Code konnte nicht erstellt werden: ' +
      ((error && error.message) || 'unbekannter Fehler');
    $('setupLoginBox').hidden = false;
  } finally {
    $('btnSetupLoginQr').disabled = !canWrite();
  }
}

async function findAdapters() {
  const field = $('adapterField');
  const select = $('setupAdapter');
  select.innerHTML = '<option value="">Suche …</option>';
  field.hidden = false;
  try {
    const list = await api('/network-adapters');
    if (!Array.isArray(list) || !list.length) {
      select.innerHTML = '<option value="">Keine Adapter gefunden</option>';
      return;
    }
    select.innerHTML = '<option value="">Adapter wählen …</option>' + list.map((item) =>
      '<option value="' + esc(item.mac) + '">' + esc(item.name) + ' · ' + esc(item.ip) +
      (item.is_default ? ' (Standard)' : '') + '</option>'
    ).join('');
  } catch (error) {
    select.innerHTML = '<option value="">Suche fehlgeschlagen</option>';
  }
}

/* ---------------- Darstellung ---------------- */

// Dekoratives Höhenprofil, unabhängig von den echten Messkurven.
function drawTerrain() {
  const paths = [];
  for (let i = 0; i < 56; i++) {
    const t = i / 55;
    paths.push(`<path opacity="${0.94 - t * 0.65}" d="M0 235
      C260 260 295 ${45 + 300*t} 460 ${128 + 135*t}
      S${655 + 145*t} ${-130 + 490*t} 930 ${140 - 75*t}"/>`);
  }
  $('terrain').innerHTML = paths.join('');
}

function mount() {
  drawTerrain();
  const plans = $('plans');
  plans.innerHTML = '';
  plans.onclick = (event) => {
    if (event.target.closest('button[data-plan-create]')) { openPlanDialog(); return; }
    const button = event.target.closest('button[data-plan]');
    if (button) runAction(() => setPlan(button.dataset.plan));
  };
  $('planDlgCancel').onclick = () => $('planDialog').close();
  $('planDlgOk').onclick = () => submitPlanDialog();
  $('planDlgName').onkeydown = (event) => {
    if (event.key === 'Enter') { event.preventDefault(); submitPlanDialog(); }
  };

  $('themePill').onclick = cycleTheme;
  const setColor = color => {
    localStorage.setItem('pcColor', color);
    applyTheme();
  };
  $('themeColor').oninput = event => setColor(event.target.value);
  $('palette').querySelectorAll('[data-color]').forEach(button => {
    button.onclick = () => setColor(button.dataset.color);
  });
  $('resetColor').onclick = () => {
    localStorage.removeItem('pcColor');
    applyTheme();
  };
  $('themeOptions').onchange = event => setTheme(event.target.value);
  if (window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').addEventListener) {
    window.matchMedia('(prefers-color-scheme: light)').addEventListener('change', applyTheme);
  }
  $('btnOptimize').onclick = () => runAction(optimizeSelected);
  $('btnAuto').onclick = () => runAction(autoOptimize);
  $('btnStopGame').onclick = () => runAction(stopOptimize);
  $('btnScan').onclick = () => runAction(scanGames);
  $('btnCleanMem').onclick = () => runAction(cleanMemory);

  // PC-Apps: Karten oeffnen die Detailansicht, Schalter starten/stoppen bzw.
  // setzen den Auto-Start.
  $('pluginApps').onclick = (event) => {
    const open = event.target.closest('button[data-open]');
    if (open) { openPluginDetailFromKey(open.dataset.open); return; }
    const start = event.target.closest('button[data-app-start]');
    if (start) { toggleAppRunning(start.dataset.appStart); return; }
    const autostart = event.target.closest('button[data-app-autostart]');
    if (autostart) toggleAppAutoStart(autostart.dataset.appAutostart);
  };
  $('pluginToolsList').onclick = (event) => {
    const button = event.target.closest('button[data-open]');
    if (!button) return;
    openPluginDetailFromKey(button.dataset.open);
  };
  $('btnPluginBack').onclick = closePluginDetail;
  $('btnSaveSettings').onclick = () => savePluginSettings();
  $('btnSaveListener').onclick = saveListenerSettings;
  loadListenerSettings();
  // Spiel-Optimierung: Verwaltung der Spiele und der Konfiguration.
  $('btnScanDetail').onclick = () => runAction(scanGamesFromDetail);
  $('btnRefreshGames').onclick = () => refreshGameDetail();
  $('btnAddKill').onclick = () => addKillEntry();
  $('btnAddCustom').onclick = () => addCustomGame();
  $('gamesList').onclick = (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.gameHide !== undefined) hideGame(button.dataset.gameHide, true);
  };
  $('gamesHidden').onclick = (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.gameShow !== undefined) hideGame(button.dataset.gameShow, false);
  };
  $('killList').onclick = (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.killRemove !== undefined) removeKillEntry(button.dataset.killRemove);
  };
  $('customGames').onclick = (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.customRemove !== undefined) removeCustomGame(button.dataset.customRemove);
  };
  // Phase W3: eigene Suchordner und der Automatik-Schalter (beides `/game-config`).
  $('btnAddScanPath').onclick = () => addScanPath();
  $('scanPathInput').addEventListener('keydown', (event) => {
    if (event.key === 'Enter') { event.preventDefault(); addScanPath(); }
  });
  $('scanPaths').onclick = (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.scanRemove !== undefined) removeScanPath(button.dataset.scanRemove);
  };
  $('gameAutoSwitch').onclick = () => {
    const on = $('gameAutoSwitch').getAttribute('aria-checked') === 'true';
    setGameAuto(!on);
  };

  $('gameSelect').onchange = () => {
    state.selectedGame = $('gameSelect').value;
    renderPlugin();
  };

  $('btnSetupNext').onclick = setupNext;
  $('btnSetupBack').onclick = () => showSetup(setupStep - 1);
  $('btnAdapters').onclick = findAdapters;
  $('setupWol').onchange = () => { $('wolFields').hidden = !$('setupWol').checked; };
  $('setupAdapter').onchange = () => {
    const mac = $('setupAdapter').value;
    if (mac) $('setupMac').value = mac;
  };

  // Login per QR-Code: Einstieg im Header und Karte im Tab „Einstellungen“.
  $('btnPhoneLogin').onclick = openPhoneLogin;
  $('btnPhoneLoginQr').onclick = generatePhoneLoginQr;
  $('btnPhoneLoginHide').onclick = () => hidePhoneQr(true);
  ['phoneLoginUser', 'phoneLoginPass'].forEach((id) => {
    const input = $(id);
    input.addEventListener('input', () => hidePhoneQr(false));
    input.addEventListener('keydown', (event) => {
      if (event.key === 'Enter') {
        event.preventDefault();
        generatePhoneLoginQr();
      }
    });
  });
  $('btnSetupLoginQr').onclick = showSetupLoginQr;

  $('btnAddDevice').onclick = addDevice;
  $('deviceUrl').addEventListener('keydown', (event) => {
    if (event.key === 'Enter') { event.preventDefault(); addDevice(); }
  });
  $('btnAddUser').onclick = addUser;

  const planSelect = $('routineCondPlan');
  planSelect.innerHTML = '<option value="">Energieplan: egal</option>' + Object.keys(PLANS).map((key) =>
    '<option value="' + key + '">' + PLANS[key] + '</option>').join('');
  $('routineTrigger').onchange = updateRoutineTriggerForm;
  document.querySelectorAll('#routineDays button').forEach((button) => {
    button.onclick = () => {
      const on = button.classList.toggle('on');
      button.setAttribute('aria-pressed', on ? 'true' : 'false');
    };
  });
  // Bedingungen: eigene Tagesgruppe (getrennt von den Tagen des Auslösers).
  document.querySelectorAll('#routineCondDays button').forEach((button) => {
    button.onclick = () => {
      const on = button.classList.toggle('on');
      button.setAttribute('aria-pressed', on ? 'true' : 'false');
    };
  });
  $('routineEvent').onchange = () => {
    // Das Minutenfeld gilt nur fuer „PC inaktiv“.
    $('routineIdle').hidden = $('routineEvent').value !== 'idle';
  };
  $('btnAddStep').onclick = () => {
    if (state.routineSteps.length >= ROUTINE_MAX_STEPS) {
      showBanner('Mehr als ' + ROUTINE_MAX_STEPS + ' Schritte sind nicht möglich.', 'warn');
      return;
    }
    state.routineSteps.push({ type: 'hibernate', delay: '60', plan: 'high', wait: '0' });
    renderRoutineSteps();
  };
  $('routineSteps').addEventListener('change', onRoutineStepInput);
  $('routineSteps').addEventListener('input', onRoutineStepInput);
  $('routineSteps').onclick = (event) => {
    const button = event.target.closest('button[data-step-remove]');
    if (!button) return;
    const index = Number(button.dataset.stepRemove);
    if (!isFinite(index)) return;
    state.routineSteps.splice(index, 1);
    renderRoutineSteps();
  };
  $('btnAddRoutine').onclick = addRoutine;
  $('routineTemplateBtns').onclick = (event) => {
    const button = event.target.closest('button[data-template]');
    if (!button) return;
    createRoutineFromTemplate(button.dataset.template);
  };
  state.routineSteps = [{ type: 'hibernate', delay: '60', plan: 'high', wait: '0' }];
  renderRoutineSteps();
  updateRoutineTriggerForm();

  // Wake & Auto-Login (ADR-002): Status lesen, ARM/DISARM nur nach Dialog.
  $('btnAutoLogonRefresh').onclick = () => refreshAutoLogon();
  $('btnAutoLogonArm').onclick = () => armAutoLogon();
  $('btnAutoLogonDisarm').onclick = () => disarmAutoLogon();
  $('autoLogonSwitch').onclick = () => {
    if (autoLogonArmed()) disarmAutoLogon(); else armAutoLogon();
  };
  $('btnAutoLogonSetup').onclick = () => setupAutoLogonTask();
  $('autoLogonPass').addEventListener('keydown', (event) => {
    if (event.key === 'Enter') { event.preventDefault(); armAutoLogon(); }
  });
  // Warnregeln (Phase C): nur `admin` darf speichern.
  $('btnAddWarning').onclick = addWarningRule;

  // Log/Verlauf (Phase W2): Filter-Chips, Suche, Export und Aufbewahrung.
  $('logFilterChips').onclick = (event) => {
    const button = event.target.closest('button[data-filter]');
    if (!button) return;
    setLogFilter(button.dataset.filter);
  };
  $('logSearch').addEventListener('input', () => {
    state.logQuery = $('logSearch').value;
    renderEvents();
  });
  $('logLines').value = String(currentLogLines());
  $('logLines').onchange = () => setLogLines($('logLines').value);
  $('btnLogRefresh').onclick = () => refreshLogTab();
  $('btnLogExport').onclick = exportLog;
  $('btnLogCopy').onclick = copyLog;
  $('btnFileLogCopy').onclick = copyFileLog;
  syncLogFilterChips();

  // Apps & Autostart fuer die Kill-Liste (Teil der Spiel-Optimierung).
  $('btnRefreshKillApps').onclick = () => refreshGameApps();
  $('btnOpenAppsPage').onclick = () => window.open(apiUrl('/apps'), '_blank', 'noopener');
  $('killAppSearch').addEventListener('input', () => {
    state.appsQuery = $('killAppSearch').value;
    renderGameApps();
  });
  const killPickHandler = (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    if (button.dataset.killAdd !== undefined) addKillEntry(button.dataset.killAdd);
    else if (button.dataset.killRemove !== undefined) removeKillEntry(button.dataset.killRemove);
  };
  $('killRunningApps').onclick = killPickHandler;
  $('killAutostartList').onclick = killPickHandler;

  $('dlgOk').onclick = () => {
    const dlg = $('dialog');
    dlg.returnValue = 'ok';
    dlg.close();
  };
  $('dlgCancel').onclick = () => {
    const dlg = $('dialog');
    dlg.returnValue = 'cancel';
    dlg.close();
  };

  document.addEventListener('visibilitychange', () => {
    if (document.hidden) {
      stopLive();
      stopPolling();
      stopSensors();
      stopWarnings();
      stopPluginDetailPolling();
      stopGameApps();
    } else {
      startLive();
      if (!state.live) startPolling();
      syncTabPolling();
      tick();
    }
  });
}

async function loadListenerSettings() {
  const card = $('listenerCard');
  if (!isOwnOrigin()) {
    // Listener-Einstellungen lassen sich nur lokal am PC aendern.
    if (card) card.hidden = true;
    return;
  }
  if (card) card.hidden = false;
  try {
    const data = await api('/listener-settings');
    $('listenerBind').value = data.bind_address || '0.0.0.0';
    $('listenerPort').value = data.port || 47821;
    $('btnSaveListener').disabled = !canWrite();
    $('listenerHint').textContent = 'Änderungen brauchen einen Neustart des PC-Service.';
  } catch (error) {
    $('listenerHint').textContent = 'Listener-Einstellungen nur lokal auf diesem PC verfügbar.';
    $('btnSaveListener').disabled = true;
  }
}

async function saveListenerSettings() {
  if (!guardWrite()) return;
  const port = Number($('listenerPort').value);
  const bind = $('listenerBind').value.trim();
  if (!Number.isInteger(port) || port < 1 || port > 65535 || !bind) {
    $('listenerHint').textContent = 'Bitte eine IP-Adresse und einen Port zwischen 1 und 65535 angeben.';
    return;
  }
  try {
    await api('/listener-settings', { method: 'POST', body: JSON.stringify({ bind_address: bind, port }) });
    $('listenerHint').textContent = 'Gespeichert. Service manuell neu starten, damit die Änderung aktiv wird.';
  } catch (error) {
    $('listenerHint').textContent = 'Speichern fehlgeschlagen: ' + error.message;
  }
}

let statusSignature = '';

function render() {
  const status = state.status;
  const connected = state.connected;

  $('connPill').className = 'pill ' + (connected ? 'ok' : 'off');
  $('connText').textContent = connected ? 'Verbunden' : 'Keine Verbindung';
  const livePill = $('livePill');
  if (livePill) livePill.hidden = !state.live;

  const name = (status && status.device_name) || (state.pairing && state.pairing.name) ||
    (status && status.host) || 'PC';
  $('deviceName').textContent = name + (isOwnOrigin() ? '' : ' · ' + state.base.replace(/^https?:\/\//, ''));

  $('statusBig').textContent = connected ? 'Online' : 'Nicht erreichbar';
  $('statusSub').textContent = connected
    ? 'Energieplan · ' + (planLabelFor(status.power_plan) || 'unbekannt') +
      (canWrite() ? '' : ' · nur Lesen')
    : 'Kein Kontakt zum Agenten';
  $('statusGlow').style.background = connected ? 'var(--grn)' : 'var(--red)';

  $('planName').textContent =
    (status && planLabelFor(status.power_plan)) || '–';
  renderPlans();

  renderStatusActions();
  renderEvents();
  renderMetrics();
  renderTimer();
  renderPlugin();
  renderDevices();
  renderUsers();
  renderPhoneLogin();
  renderRoutines();
  renderSensors();
  renderWarnings();
}

function renderStatusActions() {
  const pending = state.status ? (state.status.pending_shutdown || 0) : 0;
  const wol = !!(state.status && state.status.wol_enabled);
  const signature = state.role + '|' + (state.connected ? 'on' : 'off') + '|' + (pending > 0 ? 'pending' : 'idle') + '|' + (wol ? 'wol' : '-');
  if (signature === statusSignature) return;
  statusSignature = signature;

  const box = $('statusActions');
  if (!state.connected) {
    box.innerHTML = '<button type="button" class="ghost" data-act="retry">Erneut versuchen</button>';
  } else {
    box.innerHTML =
      '<button type="button" class="stop" data-act="shutdown"><svg class="icon" aria-hidden="true" viewBox="0 0 24 24"><path d="M12 2v10 M6.5 5a9 9 0 1 0 11 0"/></svg>Herunterfahren</button>' +
      '<button type="button" class="ghost" data-act="hibernate"><svg class="icon" aria-hidden="true" viewBox="0 0 24 24"><path d="M21 14A9 9 0 0 1 10 3a9 9 0 1 0 11 11Z"/></svg>Ruhezustand</button>' +
      (pending > 0 ? '<button type="button" class="ghost" data-act="abort">Abbrechen</button>' : '');
  }

  box.querySelectorAll('button[data-act]').forEach((button) => {
    if (button.dataset.act !== 'retry') button.disabled = !canWrite();
    button.onclick = () => {
      const act = button.dataset.act;
      if (act === 'retry') { tick(); return; }
      if (act === 'shutdown') runAction(() => shutdownNow(60));
      if (act === 'hibernate') runAction(hibernate);
      if (act === 'abort') runAction(abortShutdown);
      if (act === 'wake') runAction(wake);
    };
  });
}

let eventsSignature = '';

/* ---------------- Log/Verlauf (Phase W2) ----------------
   Quelle: `state.events` aus `GET /events` (Felder `time`, `action`, `detail`,
   `ok`; ein anderer Agent darf auch `text` liefern) und `GET /log?lines=`.

   Die Liste wird nur im Browser gefiltert und gruppiert: Filter-Chips ueber
   `action` (Fehler gewinnen immer), Suchfeld ueber Aktion und Text,
   Zeitgruppen "Heute/Gestern/Aelter". Alles, was von aussen kommt, geht durch
   `esc()`; die Logdatei bleibt reiner Text via `textContent`. */

/// Filter-Chips in fester Reihenfolge; `error` gewinnt gegen alle anderen.
const LOG_FILTERS = [
  { key: 'all', label: 'Alle' },
  { key: 'control', label: 'Steuerung' },
  { key: 'routine', label: 'Routine' },
  { key: 'plugin', label: 'PC-App' },
  { key: 'warning', label: 'Warnung' },
  { key: 'error', label: 'Fehler' },
];

/// Aktionen der Steuerung, Routinen, Plugins und Warnungen (Spiegel des Agenten).
const LOG_CONTROL_ACTIONS = ['shutdown', 'abort', 'hibernate', 'power-plan', 'wake', 'autologon'];
const LOG_ROUTINE_ACTIONS = ['routine'];
const LOG_PLUGIN_ACTIONS = ['plugin', 'games-scan', 'game-config'];
const LOG_WARNING_ACTIONS = ['warnung'];

const LOG_GROUP_ORDER = ['today', 'yesterday', 'older'];
const LOG_GROUP_LABELS = { today: 'Heute', yesterday: 'Gestern', older: 'Älter' };

/// Text eines Ereignisses: der Agent liefert `detail`, `text` gilt als Ersatz.
function eventText(event) {
  if (!event) return '';
  const detail = (event.detail === undefined || event.detail === null)
    ? '' : String(event.detail);
  if (detail) return detail;
  return (event.text === undefined || event.text === null) ? '' : String(event.text);
}

/// Kategorie eines Ereignisses; `ok === false` hat Vorrang (Fehler).
function eventCategory(event) {
  if (event && event.ok === false) return 'error';
  const action = String((event && event.action) || '').trim().toLowerCase();
  if (LOG_CONTROL_ACTIONS.indexOf(action) >= 0) return 'control';
  if (LOG_ROUTINE_ACTIONS.indexOf(action) >= 0) return 'routine';
  if (LOG_PLUGIN_ACTIONS.indexOf(action) >= 0) return 'plugin';
  if (LOG_WARNING_ACTIONS.indexOf(action) >= 0) return 'warning';
  // Alles andere (z. B. `ping`, `setup`): nur unter „Alle“ sichtbar.
  return 'other';
}

/// Suchtext normalisieren: aussen trimmen, Gross-/Kleinschreibung egal.
function normalizeLogQuery(query) {
  return String(query || '').trim().toLowerCase();
}

/// Filtert die Ereignisse nach Chip und Suchtext; die Reihenfolge bleibt.
function filterLogEvents(events) {
  const filter = state.logFilter || 'all';
  const needle = normalizeLogQuery(state.logQuery);
  return (Array.isArray(events) ? events : []).filter((event) => {
    if (filter !== 'all' && eventCategory(event) !== filter) return false;
    if (!needle) return true;
    const action = String((event && event.action) || '').toLowerCase();
    const text = eventText(event).toLowerCase();
    return action.indexOf(needle) >= 0 || text.indexOf(needle) >= 0;
  });
}

/// Lokales Datum als `YYYY-MM-DD` (Grundlage der Zeitgruppen).
function logDateKey(date) {
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return date.getFullYear() + '-' + month + '-' + day;
}

/// Gruppe eines Ereignisses. Fehlender/kaputter Zeitstempel -> „Älter“;
/// ein Datum in der Zukunft (Uhr laeuft vor) gilt als „Heute“.
function logGroupOf(event, todayKey, yesterdayKey) {
  const time = String((event && event.time) || '').trim();
  const date = time.slice(0, 10);
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return 'older';
  if (date >= todayKey) return 'today';
  if (date === yesterdayKey) return 'yesterday';
  return 'older';
}

/// Ereignisse in die drei Gruppen aufteilen; leere Gruppen entfallen.
function logSections(events, todayKey, yesterdayKey) {
  const buckets = { today: [], yesterday: [], older: [] };
  events.forEach((event) => {
    buckets[logGroupOf(event, todayKey, yesterdayKey)].push(event);
  });
  return LOG_GROUP_ORDER
    .filter((key) => buckets[key].length)
    .map((key) => ({ key, label: LOG_GROUP_LABELS[key], events: buckets[key] }));
}

/// Eine Zeile der Ereignisliste (Zeit · Aktion · Text, Fehler rot markiert).
function logRow(event) {
  const time = String((event && event.time) || '').trim();
  const clock = time.length >= 16 ? time.slice(11) : (time || '–');
  const action = String((event && event.action) || '').trim() || '–';
  const text = eventText(event);
  const failed = !!(event && event.ok === false);
  return '<div class="logrow' + (failed ? ' err' : '') + '">' +
    '<span class="lt">' + esc(clock) + '</span>' +
    '<span class="laction">' + esc(action) + '</span>' +
    '<span class="ltext">' + esc(text || '–') + '</span>' +
    (failed ? '<span class="lbadge">Fehler</span>' : '') +
    '</div>';
}

/// Eine Zeitgruppe mit Ueberschrift und ihren Zeilen.
function logSection(section) {
  return '<div class="loggroup">' +
    '<div class="loghead">' + esc(section.label) + ' · ' + section.events.length + '</div>' +
    section.events.map(logRow).join('') +
    '</div>';
}

/// Zusatz hinter dem Zaehler: aktiver Chip und Suchtext.
function logFilterSuffix() {
  const parts = [];
  const filter = LOG_FILTERS.find((entry) => entry.key === state.logFilter);
  if (filter && filter.key !== 'all') parts.push('Filter: ' + filter.label);
  const query = String(state.logQuery || '').trim();
  if (query) parts.push('Suche: „' + query + '“');
  return parts.length ? ' · ' + parts.join(' · ') : '';
}

function renderEvents() {
  const box = $('events');
  if (!box) return;
  // Nur im sichtbaren Protokoll-Tab zeichnen (Aufrufer: render(), refreshLogTab, pushEvent).
  if (state.activeTab !== 'log') return;
  const events = Array.isArray(state.events) ? state.events : [];
  const filtered = filterLogEvents(events);
  const signature = filtered.map((event) => [String((event && event.time) || ''),
    String((event && event.action) || ''), eventText(event),
    event && event.ok === false ? '1' : '0'].join('|')).join('#') +
    '#' + (state.logFilter || 'all') + '#' + normalizeLogQuery(state.logQuery);

  if (signature !== eventsSignature) {
    eventsSignature = signature;
    if (!filtered.length) {
      box.innerHTML = '<div class="empty-state">' +
        ((state.logFilter === 'all' && !normalizeLogQuery(state.logQuery))
          ? 'Noch keine Ereignisse.'
          : 'Keine Einträge für diesen Filter.') + '</div>';
    } else {
      const now = new Date();
      const todayKey = logDateKey(now);
      const yesterdayKey = logDateKey(
        new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1));
      box.innerHTML = logSections(filtered, todayKey, yesterdayKey).map(logSection).join('');
    }
  }

  const count = $('logCount');
  if (count) {
    count.textContent = filtered.length + ' von ' + events.length +
      (events.length === 1 ? ' Eintrag' : ' Einträgen') + logFilterSuffix();
  }
}

/// Chip wechseln (nichts nachladen – die Liste liegt schon im Browser).
function setLogFilter(key) {
  const known = LOG_FILTERS.some((entry) => entry.key === key);
  state.logFilter = known ? key : 'all';
  syncLogFilterChips();
  renderEvents();
}

/// Markiert den aktiven Chip (aria-pressed wie die Wochentage der Routinen).
function syncLogFilterChips() {
  const box = $('logFilterChips');
  if (!box) return;
  box.querySelectorAll('button[data-filter]').forEach((button) => {
    const on = button.dataset.filter === state.logFilter;
    button.classList.toggle('on', on);
    button.setAttribute('aria-pressed', on ? 'true' : 'false');
  });
}

/* ---- Log: Export als Textdatei (immer nur die gefilterte Liste) ---- */

/// Zeitpunkt fuer die Kopfzeile, z. B. `23.11.2026 14:05`.
function logExportStamp(date) {
  const pad = (value) => String(value).padStart(2, '0');
  return pad(date.getDate()) + '.' + pad(date.getMonth() + 1) + '.' + date.getFullYear() +
    ' ' + pad(date.getHours()) + ':' + pad(date.getMinutes());
}

/// Eine Zeile: `Zeit | Aktion | Text` und – nur bei Fehlern – `FEHLER`.
function logExportLine(event) {
  const time = String((event && event.time) || '').trim() || '-';
  const action = String((event && event.action) || '').trim() || '-';
  // Zeilenumbrueche im Text wuerden die Datei zerlegen.
  const text = eventText(event).replace(/\s+/g, ' ').trim() || '-';
  const fields = [time, action, text];
  if (event && event.ok === false) fields.push('FEHLER');
  return fields.join(' | ');
}

/// Kompletter Dateiinhalt: Kopfzeile mit PC-Name, Zeitpunkt und Anzahl.
function logExportText(events, now) {
  const list = Array.isArray(events) ? events : [];
  const name = (state.status && state.status.device_name) ||
    (state.pairing && state.pairing.name) || 'PC';
  const lines = [
    'PC Steuerung – Verlauf',
    'PC: ' + name,
    'Exportiert: ' + logExportStamp(now),
    'Einträge: ' + list.length,
    '',
  ];
  if (!list.length) lines.push('Keine Einträge für diesen Filter.');
  else list.forEach((event) => lines.push(logExportLine(event)));
  return lines.join('\r\n') + '\r\n';
}

/// Text als Datei speichern (`Blob` + `URL.createObjectURL` + `<a download>`).
function downloadText(filename, text) {
  const blob = new Blob([text], { type: 'text/plain;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.rel = 'noopener';
  link.style.display = 'none';
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  // Erst spaeter freigeben: manche Browser brauchen die URL noch kurz.
  window.setTimeout(() => URL.revokeObjectURL(url), 10000);
}

/// In die Zwischenablage kopieren; Fallback fuer Browser ohne Clipboard-API.
async function copyText(text) {
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
      return true;
    }
  } catch (error) {
    // Berechtigung verweigert -> Fallback unten
  }
  try {
    const area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', 'readonly');
    area.style.position = 'fixed';
    area.style.top = '-1000px';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    const copied = document.execCommand('copy');
    document.body.removeChild(area);
    return !!copied;
  } catch (error) {
    return false;
  }
}

/// „Exportieren“: die gefilterte Liste als `verlauf-YYYY-MM-DD.txt`.
function exportLog() {
  const events = filterLogEvents(Array.isArray(state.events) ? state.events : []);
  const now = new Date();
  downloadText('verlauf-' + logDateKey(now) + '.txt', logExportText(events, now));
  showBanner(events.length === 1 ? '1 Eintrag exportiert.'
    : events.length + ' Einträge exportiert.', 'ok');
}

/// „Kopieren“: derselbe Text wie der Export, nur in die Zwischenablage.
async function copyLog() {
  const events = filterLogEvents(Array.isArray(state.events) ? state.events : []);
  const copied = await copyText(logExportText(events, new Date()));
  if (copied) {
    showBanner('Verlauf kopiert (' + events.length +
      (events.length === 1 ? ' Eintrag).' : ' Einträge).'), 'ok');
  } else {
    showBanner('Kopieren nicht möglich: der Browser erlaubt keinen Zugriff auf die ' +
      'Zwischenablage.', 'warn');
  }
}

/// Eigener Knopf der Logdatei: kopiert genau den angezeigten Text.
async function copyFileLog() {
  const host = $('fileLog');
  const text = (host && host.textContent) || '';
  const copied = text.trim() ? await copyText(text) : false;
  if (copied) showBanner('Logdatei kopiert.', 'ok');
  else showBanner('Logdatei ist leer oder die Zwischenablage ist gesperrt.', 'warn');
}

function sparkPoints(values) {
  if (values.length < 2) return '';
  const step = 200 / (values.length - 1);
  return values.map((value, index) => {
    const x = (index * step).toFixed(1);
    const y = (60 - Math.max(0, Math.min(100, value)) * 0.56).toFixed(1);
    return x + ',' + y;
  }).join(' ');
}

function renderSpark(id, values, color) {
  const svg = $(id);
  if (!svg) return;
  if (values.length < 2) {
    svg.innerHTML = '';
    return;
  }
  const points = sparkPoints(values);
  svg.style.color = color;
  svg.innerHTML = `<polygon points="0,64 ${points} 200,64" fill="currentColor" opacity=".10"/>
    <polyline points="${points}" stroke="currentColor" vector-effect="non-scaling-stroke" fill="none"/>`;
}

function renderMetrics() {
  // Nur im sichtbaren Uebersicht-Tab zeichnen (Aufrufer: render()).
  if (state.activeTab !== 'overview') return;
  const metrics = state.metrics;
  const cpu = metrics && typeof metrics.cpu_percent === 'number' ? metrics.cpu_percent : null;
  if (cpu === null) {
    $('cpuVal').textContent = '–';
    $('cpuSub').textContent = metrics && state.connected
      ? 'erste Messung läuft …'
      : 'keine Messwerte';
  } else {
    $('cpuVal').textContent = cpu.toFixed(1).replace('.', ',') + ' %';
    $('cpuSub').textContent = metrics.cpu_cores
      ? metrics.cpu_cores + ' logische Prozessoren'
      : 'Auslastung';
  }
  renderSpark('cpuSpark', state.cpuHistory, 'var(--teal)');

  const ram = metrics && typeof metrics.ram_percent === 'number' ? metrics.ram_percent : null;
  if (ram === null) {
    $('ramVal').textContent = '–';
    $('ramSub').textContent = 'keine Messwerte';
  } else {
    $('ramVal').textContent = ram.toFixed(1).replace('.', ',') + ' %';
    $('ramSub').textContent = metrics.ram_used_mb + ' von ' + metrics.ram_total_mb + ' MB';
  }
  renderSpark('ramSpark', state.ramHistory, 'var(--blue)');
}

function ringSvg(total, remaining) {
  const circumference = 2 * Math.PI * 40;
  const ratio = total > 0 ? Math.max(0, Math.min(1, remaining / total)) : 0;
  return '<svg class="ring" viewBox="0 0 100 100" role="img" aria-label="Verbleibende Zeit">' +
    '<circle class="track" cx="50" cy="50" r="40" fill="none" stroke-width="9"/>' +
    '<circle class="progress" cx="50" cy="50" r="40" fill="none" stroke-width="9" ' +
    'stroke-linecap="round" stroke-dasharray="' + circumference.toFixed(1) + '" stroke-dashoffset="' +
    (circumference * (1 - ratio)).toFixed(1) + '"/></svg>';
}

const TIMER_MIN_S = 10;
const TIMER_MAX_S = 86400;
const TIMER_PRESETS = [1800, 3600, 7200, 14400];

function timerDraftFromSeconds(seconds) {
  const total = Math.max(0, Math.min(TIMER_MAX_S, Math.round(Number(seconds) || 0)));
  return { h: Math.floor(total / 3600), m: Math.floor((total % 3600) / 60), s: total % 60 };
}

function timerDurationText(seconds) {
  const total = Math.max(0, Math.round(seconds));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const parts = [];
  if (h) parts.push(h + ' Std.');
  if (m) parts.push(m + ' Min.');
  if (s || !parts.length) parts.push(s + ' Sek.');
  return parts.join(' ');
}

function timerClockText(seconds) {
  const end = new Date(Date.now() + Math.max(0, seconds) * 1000);
  return end.toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' }) + ' Uhr';
}

function timerFieldNumber(id) {
  const field = $(id);
  if (!field) return NaN;
  const text = String(field.value === undefined || field.value === null ? '' : field.value).trim();
  if (!text) return 0;
  if (!/^\d+$/.test(text)) return NaN;
  return Number(text);
}

function timerValidationMessage(h, m, s) {
  if (!isFinite(h) || !isFinite(m) || !isFinite(s) || h < 0 || h > 24 ||
      m < 0 || m > 59 || s < 0 || s > 59) {
    return 'Bitte ganze Zahlen eingeben: Stunden 0–24, Minuten und Sekunden 0–59.';
  }
  const total = h * 3600 + m * 60 + s;
  if (total < TIMER_MIN_S) return 'Mindestens 10 Sekunden.';
  if (total > TIMER_MAX_S) return 'Höchstens 24 Stunden.';
  return '';
}

function updateTimerDraftUI() {
  const box = $('timerBody');
  if (!box || box.dataset.mode !== 'idle') return;
  const h = timerFieldNumber('timerHours');
  const m = timerFieldNumber('timerMinutes');
  const s = timerFieldNumber('timerSeconds');
  if (isFinite(h) && isFinite(m) && isFinite(s)) state.timerDraft = { h: h, m: m, s: s };
  const error = timerValidationMessage(h, m, s);
  const total = h * 3600 + m * 60 + s;
  const numbersOk = isFinite(h) && isFinite(m) && isFinite(s);
  const duration = $('durationText');
  if (duration) duration.textContent = numbersOk ? timerDurationText(total) : '–';
  const end = $('timerEnd');
  if (end) {
    end.textContent = error ? 'Bitte gültige Dauer eingeben' : 'Geschätzter Ablauf: ' + timerClockText(total);
  }
  const errorBox = $('timerError');
  if (errorBox) {
    errorBox.textContent = error;
    errorBox.hidden = !error;
  }
  const start = box.querySelector('[data-act="schedule"]');
  if (start) start.disabled = !canWrite() || !!error;
  box.querySelectorAll('button[data-preset]').forEach((button) => {
    const active = !error && Number(button.dataset.preset) === total;
    button.classList.toggle('on', active);
    button.setAttribute('aria-pressed', active ? 'true' : 'false');
  });
}

function applyTimerDraft(next) {
  state.timerDraft = timerDraftFromSeconds(next);
  const values = [state.timerDraft.h, state.timerDraft.m, state.timerDraft.s];
  ['timerHours', 'timerMinutes', 'timerSeconds'].forEach((id, index) => {
    const field = $(id);
    if (field) field.value = String(values[index]);
  });
  updateTimerDraftUI();
}

function renderTimer() {
  const pending = state.status ? (state.status.pending_shutdown || 0) : 0;
  if (pending === 0) state.pendingTotal = null;
  // Gesamtdauer: der Agent kennt sie (`pending_seconds`), sonst die im Browser gemerkte.
  const serverTotal = state.status && state.status.pending_seconds > 0
    ? state.status.pending_seconds
    : null;
  const total = pending > 0 ? (serverTotal || state.pendingTotal) : null;
  const signature = state.role + (pending > 0 ? 'run:' + (total === null ? 'unknown' : 'known') : 'idle');
  if (signature === state.timerSignature) {
    updateTimerText();
    return;
  }
  state.timerSignature = signature;

  const box = $('timerBody');
  if (pending > 0) {
    box.dataset.mode = 'running';
    box.innerHTML =
      '<div class="timer-running">' +
        (total ? ringSvg(total, pending) : '') +
        '<div class="timer-running-text">' +
          '<span class="timer-cap">PC fährt herunter in</span>' +
          '<div id="timerText" class="timer-value"></div>' +
          '<div id="timerEnd" class="timer-end"></div>' +
        '</div>' +
      '</div>' +
      '<div class="btns timer-footer">' +
        '<button type="button" class="ghost" data-act="abort">Timer abbrechen</button>' +
      '</div>';
    box.querySelector('[data-act="abort"]').disabled = !canWrite();
    box.querySelector('[data-act="abort"]').onclick = () => runAction(abortShutdown);
  } else {
    box.dataset.mode = 'idle';
    const draft = state.timerDraft || { h: 1, m: 0, s: 0 };
    box.innerHTML =
      '<div class="timer-readout">' +
        '<span class="timer-cap">PC fährt herunter in</span>' +
        '<b id="durationText" class="timer-value"></b>' +
        '<span id="timerEnd" class="timer-end"></span>' +
      '</div>' +
      '<div class="timer-fields" role="group" aria-label="Dauer eingeben">' +
        '<label class="time-field">Stunden<input id="timerHours" type="number" inputmode="numeric" min="0" max="24" step="1" value="' + draft.h + '" aria-label="Stunden"></label>' +
        '<label class="time-field">Minuten<input id="timerMinutes" type="number" inputmode="numeric" min="0" max="59" step="1" value="' + draft.m + '" aria-label="Minuten"></label>' +
        '<label class="time-field">Sekunden<input id="timerSeconds" type="number" inputmode="numeric" min="0" max="59" step="1" value="' + draft.s + '" aria-label="Sekunden"></label>' +
      '</div>' +
      '<div class="timer-presets" role="group" aria-label="Schnellwahl">' +
        TIMER_PRESETS.map((value) =>
          '<button type="button" data-preset="' + value + '" aria-pressed="false">' + timerDurationText(value) + '</button>'
        ).join('') +
      '</div>' +
      '<p id="timerError" class="field-error" role="alert" hidden></p>' +
      '<div class="timer-footer">' +
        '<p class="card-sub">Erlaubt: 10 s bis 24 h.</p>' +
        '<button type="button" class="go" data-act="schedule">Timer starten</button>' +
      '</div>';

    ['timerHours', 'timerMinutes', 'timerSeconds'].forEach((id) => {
      const field = $(id);
      field.addEventListener('input', updateTimerDraftUI);
    });
    box.querySelectorAll('button[data-preset]').forEach((button) => {
      button.disabled = !canWrite();
      button.onclick = () => applyTimerDraft(Number(button.dataset.preset));
    });
    box.querySelector('[data-act="schedule"]').onclick = () => {
      const h = timerFieldNumber('timerHours');
      const m = timerFieldNumber('timerMinutes');
      const s = timerFieldNumber('timerSeconds');
      if (timerValidationMessage(h, m, s)) {
        updateTimerDraftUI();
        return;
      }
      const seconds = h * 3600 + m * 60 + s;
      if (!guardWrite()) return;
      askConfirm({
        title: 'Timer starten',
        text: 'PC in ' + timerDurationText(seconds) + ' herunterfahren?\n' +
          'Geschätzter Ablauf: ' + timerClockText(seconds) + '.',
        ok: 'Timer starten',
        danger: true,
      }).then((ok) => {
        if (ok) runAction(() => scheduleShutdown(seconds));
      });
    };
    updateTimerDraftUI();
  }
  updateTimerText();
}

function updateTimerText() {
  const pending = state.status ? (state.status.pending_shutdown || 0) : 0;
  const text = $('timerText');
  if (text) {
    text.textContent = pending > 0 ? fmtTime(pending) : '';
  }
  const endText = $('timerEnd');
  if (endText && pending > 0) {
    endText.textContent = 'Geschätzter Ablauf: ' + timerClockText(pending);
  }
  const total = (state.status && state.status.pending_seconds > 0)
    ? state.status.pending_seconds
    : state.pendingTotal;
  const circle = document.querySelector('#timerBody circle.progress');
  if (circle && total) {
    const circumference = 2 * Math.PI * 40;
    const ratio = Math.max(0, Math.min(1, pending / total));
    circle.setAttribute('stroke-dashoffset', (circumference * (1 - ratio)).toFixed(1));
  }
}

function renderPlugin() {
  const plugin = state.plugin;
  const select = $('gameSelect');
  const signature = state.games.map((game) => game.exe + '|' + (game.running ? '1' : '0')).join(',') +
    '#' + state.scannedAt + '#' + state.selectedGame;

  if (signature !== state.gameSignature) {
    state.gameSignature = signature;
    const options = ['<option value="">Spiel wählen …</option>'];
    if (!state.games.length) {
      options.push('<option value="" disabled>Keine Spiele gefunden – erst scannen</option>');
    }
    state.games.forEach((game) => {
      options.push(
        '<option value="' + esc(game.exe) + '">' + esc(game.name) +
        (game.running ? ' · läuft' : '') + ' · ' + esc(game.source) + '</option>'
      );
    });
    select.innerHTML = options.join('');
    select.value = state.selectedGame;
  }

  const running = !!(plugin && plugin.running);
  select.disabled = state.busy || !canWrite();
  $('btnOptimize').disabled = state.busy || running || !state.selectedGame || !canWrite();
  $('btnAuto').disabled = state.busy || running || !canWrite();
  $('btnStopGame').disabled = state.busy || !running || !canWrite();
  $('btnScan').disabled = state.busy || !canWrite();

  const line = $('pluginState');
  if (!plugin) {
    line.textContent = state.connected ? 'PC-App ist nicht installiert.' : 'PC-App wird geladen …';
  } else if (!plugin.available) {
    line.textContent = 'PC-App ist nicht installiert.';
  } else if (running) {
    const game = plugin.game ? plugin.game.split('\\').pop() : 'ohne Spiel';
    line.innerHTML = '<span class="chip">aktiv</span> ' + esc(game) + ' · seit ' +
      fmtUptime(plugin.uptime) + (plugin.auto ? ' · automatisch' : '') +
      (plugin.status ? ' · ' + esc(plugin.status) : '');
  } else {
    line.textContent = state.games.length
      ? 'PC-App ist nicht aktiv. ' + state.games.length + ' Spiele gefunden.'
      : 'PC-App ist nicht aktiv. Noch keine Spiele gescannt.';
  }
  $('pluginLog').textContent = plugin && plugin.tail ? plugin.tail.join('\n') : '';
  renderPluginTiles();
  renderPluginDetail();
}

function pluginStateText(item) {
  if (!item) return 'wird geladen …';
  if (!item.available) return 'fehlt';
  return item.running ? 'aktiv' : 'bereit';
}

function pluginKindText(item) {
  if (!item) return '–';
  return item.kind === 'javascript' ? 'JS' : 'EXE';
}

/* ---------------- PC-Apps: Karten und Werkzeuge (Phase B1) ----------------
   Installierte Apps aus `/plugins` als Karten mit An/Aus- und Auto-Start-
   Schalter; dazu eine feste Werkzeug-Kachel „Spiel-Optimierung“.
   Die App `game-optimizer` erscheint einmal als PC-App und einmal hinter der
   Werkzeug-Kachel „Spiel-Optimierung“ (Spiele, Kill-Liste). */

/// Auto-Start ist nur für Apps vorgesehen, die der Agent dafür freigibt.
/// `game-optimizer` hat bewusst keinen Auto-Start (Energieplan/Zurücksetzen).
function autoStartAllowed(item) {
  if (!item || item.id === 'game-optimizer') return false;
  return item.auto_start_allowed === true;
}

/// Kurzer Hinweis unter dem Auto-Start-Schalter.
function autoStartHint(item) {
  if (!item) return 'Auto-Start nicht verfügbar.';
  if (item.id === 'game-optimizer') return 'Die Spiel-Optimierung hat keinen Auto-Start.';
  if (item.auto_start_allowed !== true) return 'Auto-Start ist für diese App nicht verfügbar.';
  return item.auto_start ? 'Startet beim Dienststart automatisch.' : 'Beim Dienststart automatisch starten.';
}

/// Werkzeug-Kachel „Spiel-Optimierung“ (reine Anzeige).
function pluginTools() {
  const tools = [];
  const optimizer = (state.plugins || []).find((item) => item.id === 'game-optimizer');
  tools.push({
    key: 'game',
    kind: 'game',
    id: '',
    kindText: 'Spiele · Kill-Liste',
    name: 'Spiel-Optimierung',
    stateText: optimizer ? pluginStateText(optimizer) : (state.connected ? 'nicht installiert' : 'wird geladen …'),
    active: !!(optimizer && optimizer.running),
  });
  return tools;
}

const APP_TILE_ICONS = {
  game: '<svg class="icon" aria-hidden="true" viewBox="0 0 24 24"><path d="M8 6h8q4 0 5 6l1 5q0 5-6-1H8q-6 6-6 1l1-5q1-6 5-6z M6 11h4m-2-2v4 M15 12h.2 M18 10h.2"/></svg>',
};

/// Eine Werkzeug-Kachel im vorhandenen Kachel-Layout.
function toolTile(tile) {
  return '<div class="tile' + (tile.active ? ' active' : '') + '">' +
    '<div class="tile-head"><span class="tile-icon">' + (APP_TILE_ICONS[tile.kind] || APP_TILE_ICONS.game) + '</span>' +
    (tile.active ? '<span class="chip">' + esc(tile.stateText) + '</span>'
      : '<span class="pill-soft">' + esc(tile.stateText) + '</span>') + '</div>' +
    '<div class="tile-body"><div class="lab">' + esc(tile.kindText) + '</div>' +
    '<strong>' + esc(tile.name) + '</strong></div>' +
    '<div class="btns"><button type="button" class="ghost tile-open" data-open="' +
    esc(tile.key) + '">Öffnen <span aria-hidden="true">→</span></button></div>' +
    '</div>';
}

/// Eine PC-App-Karte: Name, Zustand, An/Aus, Auto-Start und „Details“.
function appCard(item, write) {
  const running = !!item.running;
  const available = item.available !== false;
  const allowed = autoStartAllowed(item);
  const kindText = pluginKindText(item) + ' · v' + (item.version || '1');
  return '<div class="app-card' + (running ? ' active' : '') + '">' +
    '<div class="app-main">' +
      '<div class="app-name">' + esc(item.name || item.id) + '</div>' +
      '<div class="app-sub">' + esc(kindText) + ' · ' + esc(pluginStateText(item)) + '</div>' +
    '</div>' +
    '<div class="app-controls">' +
      '<div class="switch-row app-switch">' +
        '<button type="button" role="switch" aria-checked="' + (running ? 'true' : 'false') + '"' +
        ' data-app-start="' + esc(item.id) + '" aria-label="App „' + esc(item.name || item.id) +
        '“ ein- oder ausschalten"' + (write && available ? '' : ' disabled') + '></button>' +
        '<div><strong>' + (running ? 'An' : 'Aus') + '</strong><span class="sub">Aktueller Lauf</span></div>' +
      '</div>' +
      '<div class="switch-row app-switch">' +
        '<button type="button" role="switch" aria-checked="' + (item.auto_start ? 'true' : 'false') + '"' +
        ' data-app-autostart="' + esc(item.id) + '" aria-label="App „' + esc(item.name || item.id) +
        '“ beim Dienststart starten"' + (write && allowed ? '' : ' disabled') + '></button>' +
        '<div><strong>Beim Dienststart starten</strong><span class="sub">' +
        esc(autoStartHint(item)) + '</span></div>' +
      '</div>' +
    '</div>' +
    '<button type="button" class="ghost app-open" data-open="plugin:' + esc(item.id) + '">Details <span aria-hidden="true">→</span></button>' +
    '</div>';
}

function renderPluginTiles() {
  const appsHost = $('pluginApps');
  const toolsHost = $('pluginToolsList');
  if (!appsHost || !toolsHost) return;
  const write = canWrite();
  const apps = state.plugins || [];
  const signature = apps.map((item) =>
    [item.id, item.name, item.kind, item.version, item.running ? '1' : '0',
     item.auto_start ? '1' : '0', item.auto_start_allowed ? '1' : '0',
     item.available ? '1' : '0'].join('|')).join('#') +
    '#' + write + '#' +
    (state.connected ? '1' : '0') + '#' +
    (state.pluginDetail ? state.pluginDetail.kind + ':' + state.pluginDetail.id : '');
  if (signature === state.pluginTileSignature) return;
  state.pluginTileSignature = signature;

  appsHost.innerHTML = apps.length
    ? apps.map((item) => appCard(item, write)).join('')
    : '<div class="empty-state"><strong>Keine PC-Apps</strong>' +
      '<span>Der Agent meldet keine installierten Apps.</span></div>';
  toolsHost.innerHTML = pluginTools().map(toolTile).join('');

  const hint = $('pluginHint');
  if (hint) {
    hint.textContent = 'Auto-Start gilt beim Start des PC-Dienstes: einmal manuell ' +
      'ausgeschaltet bleibt die App aus, bis du sie wieder einschaltest oder der Dienst ' +
      'neu startet. Ist der Dienst aus, sind alle Apps aus.';
  }
}

/* ---------------- Plugins: Detailansicht (Phasen B2/B4) ----------------
   Im selben Tab eingeblendet (`#pluginDetail`), „Zurück“ führt zum Raster.
   Die Ausgabe kommt live per SSE (`plugin-output`); nur ohne SSE fragt die
   Ansicht alle 3 s nach – nie im Hintergrund, nie in einem anderen Tab
   (Regel D1). */

function applyPluginDetailVisibility() {
  const overview = $('pluginOverview');
  const tools = $('pluginTools');
  const detail = $('pluginDetail');
  if (!overview || !detail) return;
  const onPluginsTab = state.activeTab === 'plugins';
  const showOverview = onPluginsTab && !state.pluginDetail;
  overview.hidden = !showOverview;
  if (tools) tools.hidden = !showOverview;
  detail.hidden = !onPluginsTab || !state.pluginDetail;
}

function openPluginDetailFromKey(key) {
  const text = String(key || '');
  const split = text.indexOf(':');
  const kind = split < 0 ? text : text.slice(0, split);
  const id = split < 0 ? '' : text.slice(split + 1);
  openPluginDetail(kind, id);
}

async function openPluginDetail(kind, id) {
  state.pluginDetail = { kind, id: id || '' };
  state.pluginOutput = '';
  state.pluginOutputError = '';
  state.pluginSettings = null;
  state.pluginSettingsValues = {};
  state.pluginSettingsError = '';
  state.gameDetailSignature = '';
  state.scanPathHint = '';
  state.scanPathError = false;
  state.pluginTileSignature = '';
  state.pluginDetailActionsSignature = '';
  applyPluginDetailVisibility();
  syncPluginDetailPolling();
  renderPluginDetail();
  renderPluginTiles();

  if (kind === 'plugin') {
    await refreshPluginSettings();
    await refreshPluginOutput();
  } else if (kind === 'game') {
    state.appsLoaded = false;
    state.appsError = '';
    state.appsRunning = [];
    state.appsAutostart = [];
    state.appsScannedAt = '';
    state.gameAppsSignature = '';
    syncGameAppsPolling();
    await refreshGameDetail();
    await refreshGameApps();
  }
  renderPluginDetail();
}

function closePluginDetail() {
  state.pluginDetail = null;
  state.pluginOutput = '';
  state.pluginOutputError = '';
  state.pluginSettings = null;
  state.pluginSettingsValues = {};
  state.scanPathHint = '';
  state.scanPathError = false;
  stopPluginDetailPolling();
  stopGameApps();
  state.pluginTileSignature = '';
  state.pluginDetailActionsSignature = '';
  applyPluginDetailVisibility();
  renderPluginTiles();
}

/// Zustandszeile eines Plugins in der Detailansicht (nur Anzeige).
function pluginDetailStateText(item, id) {
  if (!item) return 'PC-App „' + id + '“ ist nicht gemeldet – läuft der Agent?';
  if (!item.available) return 'App ist nicht installiert (Ordner fehlt im Datenordner).';
  if (!item.running) {
    return pluginKindText(item) + ' · bereit · v' + (item.version || '1');
  }
  const parts = [pluginKindText(item), 'aktiv', 'seit ' + fmtUptime(item.uptime || 0)];
  if (item.game) parts.push('Spiel: ' + String(item.game).split('\\').pop());
  if (item.auto) parts.push('automatisch');
  if (item.status) parts.push(item.status);
  return parts.join(' · ');
}

function renderPluginDetail() {
  if (!$('pluginDetail')) return;
  applyPluginDetailVisibility();
  const detail = state.pluginDetail;
  if (!detail) return;

  const isPlugin = detail.kind === 'plugin';
  $('detailOutputBox').hidden = !isPlugin;
  $('detailGames').hidden = detail.kind !== 'game';
  // Auto-Start-Schalter nur bei einer PC-App (Spiel-Optimierung ist ausgenommen).
  const autoStartBox = $('detailAutoStart');
  if (autoStartBox) autoStartBox.hidden = !isPlugin;
  // Hinweis: kein automatisches Beenden mehr – die App läuft bis Ausschalten/Dienstende.
  const idleInfo = $('detailIdleInfo');
  if (idleInfo) idleInfo.hidden = !isPlugin;
  const write = canWrite();

  if (isPlugin) {
    const item = (state.plugins || []).find((entry) => entry.id === detail.id) || null;
    $('detailKind').textContent = 'PC-App · ' + pluginKindText(item);
    $('detailTitle').textContent = (item && (item.name || item.id)) || detail.id;
    $('detailState').textContent = pluginDetailStateText(item, detail.id);

    const running = !!(item && item.running);
    let html = '';
    if (running) {
      html += '<button type="button" class="ghost" data-detail-act="stop"' +
        (write ? '' : ' disabled') + '>Beenden</button>';
    } else {
      html += '<button type="button" class="go" data-detail-act="start"' +
        (write && item && item.available ? '' : ' disabled') + '>Starten</button>';
    }
    html += '<button type="button" class="ghost" data-detail-act="refresh">Aktualisieren</button>';
    const box = $('detailActions');
    // Nur neu aufbauen, wenn sich der Zustand aendert – sonst gehen Fokus und
    // Handler im 2-s-Takt verloren (Rebuild + Reflow bei jedem Tick).
    const actionSignature = ['plugin', detail.id, running ? '1' : '0',
      item && item.available ? '1' : '0', write ? '1' : '0'].join('|');
    if (actionSignature !== state.pluginDetailActionsSignature) {
      state.pluginDetailActionsSignature = actionSignature;
      box.innerHTML = html;
      box.querySelectorAll('button[data-detail-act]').forEach((button) => {
        const act = button.dataset.detailAct;
        if (act === 'start') {
          button.onclick = () => runAction(() => pluginCommand('start', detail.id));
        } else if (act === 'stop') {
          button.onclick = () => runAction(() => pluginCommand('stop', detail.id));
        } else if (act === 'refresh') {
          button.onclick = () => { refreshPluginOutput(); refreshPluginSettings(); };
        }
      });
    }
    renderDetailAutoStart(item);
    // Ohne Schema (404, alter Agent, leeres Schema) bleibt der Abschnitt aus.
    $('detailSettings').hidden = !(state.pluginSettings && state.pluginSettings.length);
    renderPluginOutput();
    return;
  }

  // Spiel-Optimierung: Verwaltung (Schnellaktionen bleiben in der Übersicht).
  const optimizer = (state.plugins || []).find((item) => item.id === 'game-optimizer') || null;
  $('detailKind').textContent = 'Spiel-Optimierung · Verwaltung';
  $('detailTitle').textContent = 'Spiele und Kill-Liste';
  $('detailState').textContent = 'PC-App: ' + pluginStateText(optimizer) +
    ' · Gestartet wird sie in der Übersicht mit Spielauswahl. ' +
    'Auto-Start ist für die Spiel-Optimierung nicht verfügbar.';
  $('detailSettings').hidden = true;
  const box = $('detailActions');
  const gameSignature = ['game', 'game-optimizer', optimizer && optimizer.running ? '1' : '0', write ? '1' : '0'].join('|');
  if (gameSignature !== state.pluginDetailActionsSignature) {
    state.pluginDetailActionsSignature = gameSignature;
    if (optimizer && optimizer.running) {
      box.innerHTML = '<button type="button" class="ghost" data-detail-act="stop"' +
        (write ? '' : ' disabled') + '>App beenden</button>';
      box.querySelector('button[data-detail-act="stop"]').onclick =
        () => runAction(() => pluginCommand('stop', 'game-optimizer'));
    } else {
      box.innerHTML = '<span class="mut">Die Spiel-Optimierung läuft nicht.</span>';
    }
  }
  renderGameDetail();
}

async function confirmedProcesses() {
  const config = await api('/game-config');
  if (!config || !Array.isArray(config.kill_list)) throw new Error('Prozessliste konnte nicht geladen werden.');
  const names = config.kill_list;
  const ok = await askConfirm({ title: 'Optimierung starten?',
    text: names.length ? 'Wenn das Profil Hintergrundprogramme schließt, betrifft das diese Programme:\n\n' + names.join('\n') : 'Es sind keine Programme zum Schließen eingetragen.',
    ok: 'Starten', danger: true });
  return ok ? encodeURIComponent(JSON.stringify(names)) : null;
}

/// Start/Stop eines Plugins samt Nachladen der Liste.
async function pluginCommand(action, id) {
  let suffix = '';
  if (id === 'game-optimizer' && action === 'start') {
    const confirmed = await confirmedProcesses();
    if (confirmed === null) return;
    suffix = '?confirmed=' + confirmed;
  }
  await api('/plugins/' + encodeURIComponent(id) + '/' + action + suffix, { method: 'POST' });
  await refreshPlugin();
  if (state.pluginDetail && state.pluginDetail.kind === 'plugin') await refreshPluginOutput();
}

/// Schaltet den aktuellen Lauf einer PC-App um (POST /plugins/{id}/start|stop).
async function toggleAppRunning(id) {
  if (!guardWrite()) return;
  const item = (state.plugins || []).find((entry) => entry.id === id);
  if (!item) return;
  await runAction(() => pluginCommand(item.running ? 'stop' : 'start', id));
}

/// Schaltet den Auto-Start einer PC-App um (POST /plugins/{id}/autostart?enabled=).
async function toggleAppAutoStart(id) {
  if (!guardWrite()) return;
  const item = (state.plugins || []).find((entry) => entry.id === id);
  if (!item || !autoStartAllowed(item)) return;
  await runAction(() => setAppAutoStart(id, item.auto_start ? 0 : 1));
}

/// Sendet den Auto-Start-Wunsch und lädt die Liste neu.
async function setAppAutoStart(id, enabled) {
  await api('/plugins/' + encodeURIComponent(id) + '/autostart?enabled=' +
    (enabled ? '1' : '0'), { method: 'POST' });
  await refreshPlugin();
}

/// Auto-Start-Schalter in der Detailansicht einer PC-App (nur wenn erlaubt).
function renderDetailAutoStart(item) {
  const box = $('detailAutoStart');
  const sw = $('detailAutoStartSwitch');
  const hint = $('detailAutoStartHint');
  if (!box || !sw || !hint) return;
  const allowed = autoStartAllowed(item);
  box.hidden = !allowed;
  if (!allowed) return;
  sw.setAttribute('aria-checked', item && item.auto_start ? 'true' : 'false');
  sw.disabled = !canWrite();
  hint.textContent = autoStartHint(item);
  sw.onclick = () => toggleAppAutoStart(item.id);
}

/* ---- Plugin-Ausgabe (Live per SSE, 3-s-Fallback ohne SSE) ---- */

let pluginDetailTimer = null;

/// Stoppt den 3-s-Fallback-Timer der Ausgabe.
function stopPluginDetailPolling() {
  if (pluginDetailTimer) {
    window.clearInterval(pluginDetailTimer);
    pluginDetailTimer = null;
  }
}

/// Startet/stoppt den 3-s-Fallback-Timer passend zu Tab, Detailansicht,
/// Sichtbarkeit und SSE-Zustand. Bei live stehendem SSE laeuft kein Takt.
function syncPluginDetailPolling() {
  const active = !document.hidden && state.activeTab === 'plugins' &&
    !!state.pluginDetail && state.pluginDetail.kind === 'plugin';
  if (!active || state.live) {
    stopPluginDetailPolling();
    return;
  }
  if (!pluginDetailTimer) {
    pluginDetailTimer = window.setInterval(refreshPluginOutput, PLUGIN_OUTPUT_MS);
  }
}

async function refreshPluginOutput() {
  const detail = state.pluginDetail;
  if (!detail || detail.kind !== 'plugin') return;
  // Pflichtregel D1: nie im Hintergrund, nie in einem anderen Tab.
  if (document.hidden || state.activeTab !== 'plugins') return;
  if (!state.connected) {
    state.pluginOutputError = 'Keine Verbindung zum Agenten – keine Ausgabe.';
    renderPluginOutput();
    return;
  }
  try {
    const text = await api('/plugins/' + encodeURIComponent(detail.id) +
      '/output?lines=' + PLUGIN_OUTPUT_LINES);
    state.pluginOutput = typeof text === 'string' ? text : String(text || '');
    state.pluginOutputError = '';
  } catch (error) {
    state.pluginOutputError = 'Ausgabe konnte nicht geladen werden: ' + error.message;
  }
  renderPluginOutput();
}

function renderPluginOutput() {
  const box = $('detailOutput');
  if (!box) return;
  const detail = state.pluginDetail;
  if (!detail || detail.kind !== 'plugin') {
    box.textContent = '';
    return;
  }
  if (state.pluginOutputError) {
    box.textContent = state.pluginOutputError;
    return;
  }
  const text = (state.pluginOutput || '').trim();
  box.textContent = text || 'Noch keine Ausgabe.';
}

/* ---- Plugin-Einstellungen (Schema aus dem Manifest) ---- */

/// Wert eines Felds: gespeicherter Wert, sonst `default` aus dem Schema.
function settingValue(field) {
  const values = state.pluginSettingsValues || {};
  if (Object.prototype.hasOwnProperty.call(values, field.key)) return values[field.key];
  return field.default;
}

function renderPluginSettings() {
  const box = $('detailSettings');
  const host = $('detailSettingsFields');
  if (!box || !host) return;
  const schema = state.pluginSettings;
  if (!schema || !schema.length) {
    box.hidden = true;
    host.innerHTML = '';
    return;
  }
  box.hidden = false;
  const write = canWrite();
  host.innerHTML = schema.map((field) => {
    const key = esc(field.key);
    const label = esc(field.label || field.key);
    const id = 'set_' + field.key;
    const value = settingValue(field);
    if (field.type === 'switch') {
      return '<div class="checkline">' +
        '<button type="button" id="' + id + '" class="switch" role="switch" aria-checked="' +
        (value === true ? 'true' : 'false') + '" data-setting="' + key + '" aria-label="' +
        label + '"' + (write ? '' : ' disabled') + '></button>' +
        '<label for="' + id + '">' + label + '</label></div>';
    }
    if (field.type === 'select') {
      const options = Array.isArray(field.options) ? field.options : [];
      return '<div class="field"><label for="' + id + '">' + label + '</label>' +
        '<select id="' + id + '" data-setting="' + key + '"' + (write ? '' : ' disabled') + '>' +
        options.map((option) => '<option value="' + esc(option) + '"' +
          (option === value ? ' selected' : '') + '>' + esc(option) + '</option>').join('') +
        '</select></div>';
    }
    if (field.type === 'number') {
      const min = typeof field.min === 'number' ? ' min="' + field.min + '"' : '';
      const max = typeof field.max === 'number' ? ' max="' + field.max + '"' : '';
      const text = (value === null || value === undefined) ? '' : String(value);
      return '<div class="field"><label for="' + id + '">' + label + '</label>' +
        '<input id="' + id + '" data-setting="' + key + '" type="number" step="1"' + min + max +
        ' value="' + esc(text) + '"' + (write ? '' : ' disabled') + '></div>';
    }
    const text = (value === null || value === undefined) ? '' : String(value);
    return '<div class="field"><label for="' + id + '">' + label + '</label>' +
      '<input id="' + id + '" data-setting="' + key + '" value="' + esc(text) + '"' +
      (write ? '' : ' disabled') + '></div>';
  }).join('');

  // Schalter sind Knoepfe mit aria-checked (wie bei den Warnregeln).
  host.querySelectorAll('button.switch[data-setting]').forEach((button) => {
    button.onclick = () => {
      const on = button.getAttribute('aria-checked') === 'true';
      button.setAttribute('aria-checked', on ? 'false' : 'true');
    };
  });
  $('btnSaveSettings').disabled = !write;
  $('detailSettingsHint').textContent = state.pluginSettingsError
    ? state.pluginSettingsError
    : (write ? 'Die Werte gelten ab dem nächsten Start der App.'
      : 'Diese Sitzung hat nur Lesezugriff.');
}

async function refreshPluginSettings() {
  const detail = state.pluginDetail;
  if (!detail || detail.kind !== 'plugin') return;
  if (!state.connected) return;
  state.pluginSettingsError = '';
  try {
    const data = await api('/plugins/' + encodeURIComponent(detail.id) + '/settings');
    const schema = data && Array.isArray(data.schema) ? data.schema : [];
    // Leeres Schema (oder 404) = kein Einstellungs-Abschnitt.
    state.pluginSettings = schema.length ? schema : null;
    state.pluginSettingsValues = (schema.length && data && data.values &&
      typeof data.values === 'object') ? data.values : {};
  } catch (error) {
    state.pluginSettings = null;
    state.pluginSettingsValues = {};
    if (error && error.status && error.status !== 404) {
      state.pluginSettingsError = 'Einstellungen nicht lesbar: ' + error.message;
    }
  }
  renderPluginSettings();
}

/// Liest die Felder, prueft Zahlen gegen min/max und speichert den ganzen Satz.
async function savePluginSettings() {
  const detail = state.pluginDetail;
  if (!detail || detail.kind !== 'plugin' || !state.pluginSettings) return;
  if (!guardWrite()) return;

  const values = {};
  const schema = state.pluginSettings;
  for (let i = 0; i < schema.length; i++) {
    const field = schema[i];
    const input = document.querySelector('[data-setting="' + field.key + '"]');
    if (!input) continue;
    if (field.type === 'switch') {
      values[field.key] = input.getAttribute('aria-checked') === 'true';
    } else if (field.type === 'number') {
      const raw = String(input.value || '').trim().replace(',', '.');
      const number = raw === '' ? NaN : Number(raw);
      if (!isFinite(number)) {
        showBanner('„' + (field.label || field.key) + '“ braucht eine Zahl.', 'warn');
        return;
      }
      if (typeof field.min === 'number' && number < field.min) {
        showBanner('„' + (field.label || field.key) + '“ muss mindestens ' + field.min +
          ' sein.', 'warn');
        return;
      }
      if (typeof field.max === 'number' && number > field.max) {
        showBanner('„' + (field.label || field.key) + '“ darf höchstens ' + field.max +
          ' sein.', 'warn');
        return;
      }
      values[field.key] = number;
    } else {
      values[field.key] = String(input.value || '');
    }
  }

  $('btnSaveSettings').disabled = true;
  try {
    const answer = await api('/plugins/' + encodeURIComponent(detail.id) + '/settings', {
      method: 'POST',
      body: JSON.stringify({ values }),
    });
    // Der Agent antwortet mit dem vollstaendigen Satz – der gilt jetzt.
    state.pluginSettingsValues = (answer && answer.values && typeof answer.values === 'object')
      ? answer.values : values;
    state.pluginSettingsError = '';
    clearBanner();
    renderPluginSettings();
    $('detailSettingsHint').textContent = 'Gespeichert um ' +
      new Date().toLocaleTimeString('de-DE') + '.';
    await refreshPlugin();
  } catch (error) {
    // 400/422/404: `detail` des Agenten steht in `error.message`.
    showBanner('Einstellungen nicht gespeichert: ' + error.message, 'warn');
  } finally {
    $('btnSaveSettings').disabled = !canWrite();
    render();
  }
}

/* ---------------- Spiel-Optimierung: Spiele und Konfiguration (Phase B4) --- */

function normalizeGameConfig(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const strings = (value) => (Array.isArray(value)
    ? value.filter((entry) => typeof entry === 'string' && entry.trim() !== '')
    : []);
  const custom = Array.isArray(raw.custom)
    ? raw.custom
      .filter((entry) => entry && typeof entry.exe === 'string' && entry.exe.trim() !== '')
      .map((entry) => ({
        name: (typeof entry.name === 'string' && entry.name.trim()) ? entry.name : entry.exe,
        exe: entry.exe,
        source: (typeof entry.source === 'string' && entry.source) ? entry.source : 'manuell',
      }))
    : [];
  // Spiel-Profile (nur aus der Android-App) unveraendert mittragen, damit
  // Aenderungen hier sie beim POST /game-config nicht ueberschreiben.
  const gameProfiles = (raw.game_profiles && typeof raw.game_profiles === 'object'
    && !Array.isArray(raw.game_profiles)) ? raw.game_profiles : {};
  return {
    kill_list: strings(raw.kill_list),
    scan_paths: strings(raw.scan_paths),
    auto: raw.auto === true,
    hidden: strings(raw.hidden),
    custom,
    game_profiles: gameProfiles,
  };
}

async function refreshGameDetail() {
  if (!state.connected) return;
  await refreshGames();
  try {
    state.gameConfig = normalizeGameConfig(await api('/game-config'));
    state.gameConfigError = '';
  } catch (error) {
    state.gameConfig = null;
    state.gameConfigError = 'Spiel-Konfiguration nicht verfügbar: ' + error.message;
  }
  state.gameDetailSignature = '';
  renderGameDetail();
}

function gameConfigOrEmpty() {
  return state.gameConfig || {
    kill_list: [], scan_paths: [], auto: false, hidden: [], custom: [], game_profiles: {},
  };
}

/// Speichert den kompletten Satz (`POST /game-config` ersetzt alles).
/// Liefert `true` bei Erfolg (die Aufrufer leeren danach ihre Eingabefelder).
async function saveGameConfig(patch) {
  if (!guardWrite()) return false;
  // Ohne geladene Konfiguration nicht speichern: POST ersetzt den ganzen Satz,
  // ein leerer Ersatz würde die echten Einstellungen überschreiben.
  if (!state.gameConfig) {
    showBanner('Spiel-Konfiguration ist nicht geladen – Änderungen sind gesperrt.', 'warn');
    return false;
  }
  const body = Object.assign({}, gameConfigOrEmpty(), patch);
  try {
    await api('/game-config', { method: 'POST', body: JSON.stringify(body) });
    state.gameConfig = normalizeGameConfig(body);
    state.gameConfigError = '';
    clearBanner();
  } catch (error) {
    showBanner('Spiel-Konfiguration nicht gespeichert: ' + error.message, 'warn');
    return false;
  }
  await refreshGameDetail();
  render();
  return true;
}

async function scanGamesFromDetail() {
  await api('/games/scan', { method: 'POST' });
  await refreshGameDetail();
}

async function hideGame(exe, hide) {
  if (!guardWrite()) return;
  const config = gameConfigOrEmpty();
  const hidden = config.hidden.filter((entry) => entry !== exe);
  if (hide) hidden.push(exe);
  await saveGameConfig({ hidden });
}

/// Prozessnamen vergleichen ohne `.exe` und unabhaengig von der Schreibweise.
function killStem(name) {
  return String(name || '').trim().toLowerCase().replace(/\.exe$/i, '');
}

function killContains(list, name) {
  const stem = killStem(name);
  return stem !== '' && (list || []).some((entry) => killStem(entry) === stem);
}

async function addKillEntry(picked) {
  if (!guardWrite()) return;
  const fromPicker = typeof picked === 'string';
  const input = $('killInput');
  const name = (fromPicker ? picked : String((input && input.value) || '')).trim();
  if (!name) {
    showBanner('Bitte einen Prozessnamen angeben, z. B. Discord.exe', 'warn');
    return;
  }
  const config = gameConfigOrEmpty();
  if (killContains(config.kill_list, name)) {
    showBanner('„' + name + '“ steht schon in der Kill-Liste.', 'warn');
    return;
  }
  const saved = await saveGameConfig({ kill_list: config.kill_list.concat([name]) });
  if (saved && !fromPicker && input) input.value = '';
}

async function removeKillEntry(name) {
  if (!guardWrite()) return;
  const config = gameConfigOrEmpty();
  await saveGameConfig({
    kill_list: config.kill_list.filter((entry) => killStem(entry) !== killStem(name)),
  });
}

async function addCustomGame() {
  if (!guardWrite()) return;
  const name = String($('customName').value || '').trim();
  const exe = String($('customExe').value || '').trim();
  if (!exe) {
    showBanner('Bitte den Pfad zur EXE angeben.', 'warn');
    return;
  }
  const config = gameConfigOrEmpty();
  if (config.custom.some((entry) => entry.exe.toLowerCase() === exe.toLowerCase())) {
    showBanner('Dieses Spiel steht schon in der Liste.', 'warn');
    return;
  }
  const saved = await saveGameConfig({
    custom: config.custom.concat([{ name: name || exe, exe, source: 'manuell' }]),
  });
  if (saved) {
    $('customName').value = '';
    $('customExe').value = '';
  }
}

async function removeCustomGame(exe) {
  if (!guardWrite()) return;
  const config = gameConfigOrEmpty();
  await saveGameConfig({ custom: config.custom.filter((entry) => entry.exe !== exe) });
}

/* ---- Eigene Suchordner und Automatik (Phase W3) ----
   Beides liegt in `/game-config` und wird über denselben Weg gespeichert
   (`POST` ersetzt den kompletten Satz; hier also immer der geladene Satz plus
   genau dieses eine Feld). */

/// Vergleichsform eines Ordnerpfads: `\` und `/` gelten gleich, Gross/Klein
/// egal, ein Trenner am Ende zählt nicht (Windows-Pfade). `C:\` bleibt `c:\`.
function scanPathKey(path) {
  const text = String(path || '').trim();
  if (!text) return '';
  const trimmed = text.replace(/[\\/]+$/, '');
  const key = trimmed.replace(/\//g, '\\').toLowerCase();
  return /^[a-z]:$/.test(key) ? key + '\\' : key;
}

/// Rückmeldung im Abschnitt: Text plus (bei Ablehnung) Fehlerfarbe.
function setScanPathHint(text, isError) {
  state.scanPathHint = text || '';
  state.scanPathError = !!isError;
  renderGameDetail();
}

async function addScanPath() {
  if (!guardWrite()) return;
  const input = $('scanPathInput');
  if (!input) return;
  // Nur Leerzeichen ist keine Eingabe – der Ordnername selbst darf aber
  // Leerzeichen enthalten, deshalb wird nur aussen getrimmt.
  const path = String(input.value || '').trim();
  if (!path) {
    setScanPathHint('Bitte einen Ordner angeben, z. B. D:\\Spiele.', true);
    input.focus();
    return;
  }
  const config = gameConfigOrEmpty();
  const key = scanPathKey(path);
  if (config.scan_paths.some((entry) => scanPathKey(entry) === key)) {
    setScanPathHint('„' + path + '“ steht schon in den Suchordnern.', true);
    return;
  }
  const saved = await saveGameConfig({ scan_paths: config.scan_paths.concat([path]) });
  if (saved) {
    input.value = '';
    setScanPathHint('„' + path + '“ hinzugefügt – wirkt beim nächsten „Spiele suchen“.', false);
  }
}

async function removeScanPath(path) {
  if (!guardWrite()) return;
  const config = gameConfigOrEmpty();
  const key = scanPathKey(path);
  const remaining = config.scan_paths.filter((entry) => scanPathKey(entry) !== key);
  const saved = await saveGameConfig({ scan_paths: remaining });
  if (saved) setScanPathHint('„' + path + '“ entfernt.', false);
}

/// Schalter „Laufendes Spiel automatisch erkennen“ (`game-config.auto`).
async function setGameAuto(on) {
  if (!guardWrite()) return;
  const saved = await saveGameConfig({ auto: !!on });
  if (!saved) {
    // Der Schalter zeigt weiter den gespeicherten Wert – kein Schalter, der lügt.
    state.gameDetailSignature = '';
    renderGameDetail();
  }
}

/// Pfad für die Anzeige kürzen; der volle Pfad bleibt im `data`-Attribut.
function shortExe(exe) {
  const text = String(exe || '');
  const parts = text.split(/[\\/]/).filter(Boolean);
  if (parts.length <= 3) return text;
  return '…\\' + parts.slice(-3).join('\\');
}

function renderGameDetail() {
  const listBox = $('gamesList');
  if (!listBox) return;
  const write = canWrite();
  const games = Array.isArray(state.games) ? state.games : [];
  const config = gameConfigOrEmpty();
  const signature = JSON.stringify(games) + '#' + JSON.stringify(config) + '#' +
    state.scannedAt + '#' + write + '#' + state.gameConfigError + '#' +
    state.scanPathHint + '#' + state.scanPathError;
  if (signature === state.gameDetailSignature) return;
  state.gameDetailSignature = signature;

  const visible = games.filter((game) => !game.hidden);
  const flagged = games.filter((game) => game.hidden);

  listBox.innerHTML = visible.length
    ? visible.map((game) =>
      '<div class="devrow">' +
      '<span class="dot ' + (game.running ? 'ok' : '') + '" aria-hidden="true"></span>' +
      '<div class="grow">' + esc(game.name) +
      '<div class="sub">' + esc(shortExe(game.exe)) + ' · ' + esc(game.source || 'unbekannt') +
      (game.running ? ' · läuft' : '') + '</div></div>' +
      (write ? '<button type="button" data-game-hide="' + esc(game.exe) + '">Ausblenden</button>'
        : '<span class="chip">sichtbar</span>') +
      '</div>').join('')
    : '<div class="mut">Keine Spiele gefunden – „Spiele suchen“ startet den Scan.</div>';

  // Ausgeblendet: die Konfiguration gewinnt, Markierungen aus /games kommen dazu.
  const hiddenEntries = config.hidden.slice();
  flagged.forEach((game) => {
    if (hiddenEntries.indexOf(game.exe) < 0) hiddenEntries.push(game.exe);
  });
  $('gamesHidden').innerHTML = hiddenEntries.length
    ? hiddenEntries.map((entry) =>
      '<div class="devrow">' +
      '<div class="grow">' + esc(entry) + '</div>' +
      (write ? '<button type="button" data-game-show="' + esc(entry) + '">Einblenden</button>'
        : '<span class="chip">ausgeblendet</span>') +
      '</div>').join('')
    : '<div class="mut">Nichts ausgeblendet.</div>';

  $('killList').innerHTML = config.kill_list.length
    ? config.kill_list.map((entry) =>
      '<div class="devrow">' +
      '<div class="grow">' + esc(entry) + '</div>' +
      (write ? '<button type="button" data-kill-remove="' + esc(entry) + '">Entfernen</button>' : '') +
      '</div>').join('')
    : '<div class="mut">Kill-Liste ist leer.</div>';

  $('customGames').innerHTML = config.custom.length
    ? config.custom.map((entry) =>
      '<div class="devrow">' +
      '<div class="grow">' + esc(entry.name) +
      '<div class="sub">' + esc(entry.exe) + '</div></div>' +
      (write ? '<button type="button" data-custom-remove="' + esc(entry.exe) + '">Entfernen</button>'
        : '') +
      '</div>').join('')
    : '<div class="mut">Noch kein eigenes Spiel.</div>';

  // Eigene Suchordner: Liste mit „Entfernen“, Eingabe steht fest im HTML (der
  // Text geht beim Neuzeichnen der Liste nicht verloren).
  $('scanPaths').innerHTML = config.scan_paths.length
    ? config.scan_paths.map((entry) =>
      '<div class="devrow">' +
      '<div class="grow" title="' + esc(entry) + '">' + esc(entry) + '</div>' +
      (write ? '<button type="button" data-scan-remove="' + esc(entry) + '">Entfernen</button>'
        : '<span class="chip">Suchordner</span>') +
      '</div>').join('')
    : '<div class="mut">Noch kein eigener Ordner.</div>';

  const scanHint = $('scanPathHint');
  scanHint.textContent = state.scanPathHint ||
    (write ? 'Neue Ordner gelten beim nächsten „Spiele suchen“.'
      : 'Diese Sitzung hat nur Lesezugriff.');
  scanHint.className = state.scanPathError ? 'mut err' : 'mut';

  const pathInput = $('scanPathInput');
  const addPathButton = $('btnAddScanPath');
  if (pathInput) pathInput.disabled = !write;
  if (addPathButton) addPathButton.disabled = !write;

  // Automatik-Schalter zeigt immer den gespeicherten Wert aus `/game-config`.
  const autoSwitch = $('gameAutoSwitch');
  if (autoSwitch) {
    autoSwitch.setAttribute('aria-checked', config.auto ? 'true' : 'false');
    autoSwitch.disabled = !write;
  }

  $('gamesHint').textContent = 'Scan: ' + (state.scannedAt || 'noch nie') + ' · ' +
    visible.length + ' sichtbar, ' + hiddenEntries.length + ' ausgeblendet.';

  $('gameConfigHint').textContent = state.gameConfigError
    ? state.gameConfigError
    : (write
      ? 'Kill-Liste und eigene Spiele gelten sofort, der Automatik-Schalter beim ' +
        'nächsten Start der Optimierung.'
      : 'Diese Sitzung hat nur Lesezugriff.');
  renderGameApps();
}

/* ---------------- Systemwerte (Phase A2/D1) ----------------
   Quelle: `sensors` aus dem SSE-Stand (`state`), solange SSE live ist.
   GET /sensors bleibt Fallback: nur bei offenem Tab „Systemwerte“ im Takt
   5 s; im Hintergrund und in fremden Tabs wird nie gezeichnet (Regel D1).
   Fehlende Werte bleiben fehlend: kein 0 %, keine Schätzung. */

const SENSOR_UNAVAILABLE = 'Nicht verfügbar';

/// Eine Nachkommastelle mit Komma (deutsche Schreibweise).
function num1(value) {
  return (Math.round(value * 10) / 10).toFixed(1).replace('.', ',');
}

function pctText(value) {
  return num1(value) + ' %';
}

function mbText(mb) {
  return Math.round(mb).toLocaleString('de-DE') + ' MB';
}

function gbText(gb) {
  return num1(gb) + ' GB';
}

/// Der Agent liefert `rx_bps`/`tx_bps` als Bytes pro Sekunde (trotz „bps“).
/// Deshalb durchgehend MB/s bzw. kB/s – nie Bits und Bytes gemischt.
function rateText(bytesPerSecond) {
  if (typeof bytesPerSecond !== 'number' || !isFinite(bytesPerSecond)) return '–';
  const mb = bytesPerSecond / 1048576;
  if (mb >= 1) return num1(mb) + ' MB/s';
  const kb = bytesPerSecond / 1024;
  if (kb >= 1) return Math.round(kb) + ' kB/s';
  return Math.round(bytesPerSecond) + ' B/s';
}

/// Großer Wert in einer Kachel; `plain` nimmt die kleinere Textgröße (.txt).
function setBigText(id, text, plain) {
  const el = $(id);
  if (!el) return;
  el.textContent = text;
  el.classList.toggle('txt', !!plain);
}

/// Farbe eines Balkens nach Auslastung (nur Darstellung, kein Messwert).
function meterClass(percent) {
  if (typeof percent !== 'number') return '';
  if (percent >= 90) return 'danger';
  return percent >= 75 ? 'warn' : '';
}

function setMeter(id, percent) {
  const bar = $(id);
  if (!bar) return;
  const value = typeof percent === 'number' ? Math.max(0, Math.min(100, percent)) : null;
  bar.className = value === null ? '' : meterClass(value);
  bar.style.width = value === null ? '0%' : value.toFixed(1) + '%';
}

/// Lüfter/Temperaturen: nur `available` und `reason` – nie Werte erfinden.
function renderSensorText(idVal, idSub, part, fallback) {
  setBigText(idVal, SENSOR_UNAVAILABLE, true);
  const sub = $(idSub);
  if (sub) sub.textContent = (part && part.reason) || fallback;
}

/// Ein Lüfter- oder Temperaturwert mit Einheit.
function sensorEntryText(kind, value) {
  if (kind === 'fans') return Math.round(value).toLocaleString('de-DE') + ' U/min';
  return num1(value) + ' °C';
}

/// Lüfter/Temperaturen: echte Einzelwerte als Liste, sonst ehrlich
/// „Nicht verfügbar“ mit Grund. Agenten ohne `entries` bleiben kompatibel.
function renderSensorGroup(idVal, idSub, idList, part, fallback, kind) {
  const list = $(idList);
  const entries = (part && part.available !== false && Array.isArray(part.entries))
    ? part.entries.filter(e => e && typeof e.name === 'string' && e.name.trim() &&
        typeof e.value === 'number' && isFinite(e.value))
    : [];
  if (!part || part.available === false || !entries.length) {
    renderSensorText(idVal, idSub, part, fallback);
    if (list) list.innerHTML = '';
    return;
  }
  setBigText(idVal, sensorEntryText(kind, entries[0].value), false);
  const sub = $(idSub);
  if (sub) {
    sub.textContent = kind === 'fans'
      ? entries.length + ' Lüfter'
      : entries.length + (entries.length === 1 ? ' Sensor' : ' Sensoren');
  }
  if (list) {
    list.innerHTML = entries.map(e =>
      '<div class="sensor-row"><span>' + esc(e.name) + '</span><b>' +
      esc(sensorEntryText(kind, e.value)) + '</b></div>').join('');
  }
}

/// Zählt aufeinanderfolgende Antworten ohne Wert. Der erste Durchlauf ist bei
/// CPU/RAM/GPU/Netzwerk normal (noch keine zwei Stichproben); bleibt der Wert
/// danach `null`, gilt er als nicht lesbar statt als „wird ermittelt“.
function sensorNullRound(key, missing) {
  const seen = missing ? (state.sensorNulls[key] || 0) + 1 : 0;
  state.sensorNulls[key] = seen;
  return seen;
}

function diskRow(disk) {
  const used = typeof disk.percent === 'number'
    ? Math.max(0, Math.min(100, disk.percent))
    : null;
  const cls = used === null ? '' : meterClass(used);
  // Punkt: grün = reichlich frei, rot = fast voll, grau = dazwischen/unbekannt.
  const dot = used === null ? '' : (used >= 90 ? 'off' : (used < 75 ? 'ok' : ''));
  const free = typeof disk.free_gb === 'number' ? gbText(disk.free_gb) + ' frei' : 'frei unbekannt';
  const total = typeof disk.total_gb === 'number' ? ' von ' + gbText(disk.total_gb) : '';
  return '<div class="devrow">' +
    '<span class="dot ' + dot + '" aria-hidden="true"></span>' +
    '<div class="grow">' + esc(disk.name || 'Laufwerk') +
    '<div class="sub">' + esc(free + total) + '</div>' +
    '<div class="meter"><span class="' + cls + '" style="width:' +
    (used === null ? '0' : used.toFixed(1)) + '%"></span></div>' +
    '</div>' +
    '<span class="chip">' + (used === null ? SENSOR_UNAVAILABLE : num1(used) + ' %') + '</span>' +
    '</div>';
}

function renderSensors() {
  // Regel D1: nie im Hintergrund und nie in einem fremden Tab zeichnen.
  if (document.hidden || state.activeTab !== 'system') return;
  if (!$('sysCpuVal')) return;
  const signature = JSON.stringify(state.sensors) + '#' + state.sensorsAt +
    '#' + state.sensorsError + '#' + (state.live ? 'live' : 'poll');
  if (signature === state.sensorsSignature) return;
  state.sensorsSignature = signature;

  const data = state.sensors;
  const hint = $('sensUpdated');
  if (state.sensorsError) {
    hint.textContent = state.sensorsError;
  } else if (!data) {
    hint.textContent = 'Systemwerte werden geladen …';
  } else {
    hint.textContent = 'Stand: ' + new Date(state.sensorsAt).toLocaleTimeString('de-DE') +
      (state.live
        ? ' · Live über SSE, nur solange dieser Tab offen ist.'
        : ' · Abfrage alle 5 s, nur solange dieser Tab offen ist.');
  }

  // CPU: die erste Antwort des Agenten hat `percent: null`.
  const cpu = data && data.cpu;
  if (!data) {
    setBigText('sysCpuVal', '…', true);
    $('sysCpuSub').textContent = 'wird geladen …';
  } else if (!cpu || cpu.available === false) {
    renderSensorText('sysCpuVal', 'sysCpuSub', cpu, 'Der Agent liefert keinen Prozessorwert.');
  } else if (typeof cpu.percent !== 'number') {
    if (sensorNullRound('cpu', true) <= 1) {
      setBigText('sysCpuVal', 'Messwert wird ermittelt …', true);
      $('sysCpuSub').textContent = cpu.cores ? cpu.cores + ' Kerne' : 'erste Messung läuft';
    } else {
      renderSensorText('sysCpuVal', 'sysCpuSub', cpu, 'Der Agent meldet keinen Prozessorwert.');
    }
  } else {
    sensorNullRound('cpu', false);
    setBigText('sysCpuVal', pctText(cpu.percent), false);
    $('sysCpuSub').textContent = cpu.cores ? cpu.cores + ' Kerne' : 'Auslastung';
  }

  // Arbeitsspeicher
  const ram = data && data.ram;
  if (!data) {
    setBigText('sysRamVal', '…', true);
    $('sysRamSub').textContent = 'wird geladen …';
    setMeter('sysRamBar', null);
  } else if (!ram || ram.available === false) {
    renderSensorText('sysRamVal', 'sysRamSub', ram, 'Der Agent liefert keinen Speicherwert.');
    setMeter('sysRamBar', null);
  } else if (typeof ram.percent !== 'number') {
    if (sensorNullRound('ram', true) <= 1) {
      setBigText('sysRamVal', 'Messwert wird ermittelt …', true);
      $('sysRamSub').textContent = 'erste Messung läuft';
    } else {
      renderSensorText('sysRamVal', 'sysRamSub', ram, 'Der Agent meldet keinen Speicherwert.');
    }
    setMeter('sysRamBar', null);
  } else {
    sensorNullRound('ram', false);
    setBigText('sysRamVal', pctText(ram.percent), false);
    $('sysRamSub').textContent =
      (typeof ram.used_mb === 'number' && typeof ram.total_mb === 'number')
        ? mbText(ram.used_mb) + ' von ' + mbText(ram.total_mb)
        : 'belegter Arbeitsspeicher';
    setMeter('sysRamBar', ram.percent);
  }

  // Grafikkarte
  const gpu = data && data.gpu;
  if (!data) {
    setBigText('sysGpuVal', '…', true);
    $('sysGpuName').textContent = '';
    $('sysGpuSub').textContent = 'wird geladen …';
  } else if (!gpu || gpu.available === false) {
    renderSensorText('sysGpuVal', 'sysGpuSub', gpu, 'Der Agent liefert keinen Grafikwert.');
    $('sysGpuName').textContent = '';
  } else if (typeof gpu.percent !== 'number') {
    $('sysGpuName').textContent = gpu.name || '';
    if (sensorNullRound('gpu', true) <= 1) {
      setBigText('sysGpuVal', 'Messwert wird ermittelt …', true);
      $('sysGpuSub').textContent = 'erste Messung läuft';
    } else {
      renderSensorText('sysGpuVal', 'sysGpuSub', gpu, 'Der Agent meldet keinen Grafikwert.');
    }
  } else {
    sensorNullRound('gpu', false);
    setBigText('sysGpuVal', pctText(gpu.percent), false);
    $('sysGpuName').textContent = gpu.name || 'Grafikkarte';
    $('sysGpuSub').textContent =
      (typeof gpu.memory_used_mb === 'number' && typeof gpu.memory_total_mb === 'number')
        ? 'Speicher ' + mbText(gpu.memory_used_mb) + ' von ' + mbText(gpu.memory_total_mb)
        : 'Auslastung';
  }

  // Netzwerk
  const net = data && data.network;
  if (!data) {
    setBigText('sysNetName', '…', true);
    $('sysNetRx').textContent = 'Empfang –';
    $('sysNetTx').textContent = 'Senden –';
  } else if (!net || net.available === false) {
    renderSensorText('sysNetName', 'sysNetRx', net, 'Der Agent liefert keine Netzwerkwerte.');
    $('sysNetTx').textContent = '';
  } else {
    setBigText('sysNetName', net.name || 'Netzwerk', true);
    // Erst die zweite Stichprobe ergibt eine Rate; bleibt sie aus: „nicht messbar“.
    const hasRate = typeof net.rx_bps === 'number' || typeof net.tx_bps === 'number';
    const unknown = sensorNullRound('net', !hasRate) <= 1
      ? 'Messwert wird ermittelt …'
      : 'nicht messbar';
    $('sysNetRx').textContent = 'Empfang: ' +
      (typeof net.rx_bps === 'number' ? rateText(net.rx_bps) : unknown);
    $('sysNetTx').textContent = 'Senden: ' +
      (typeof net.tx_bps === 'number' ? rateText(net.tx_bps) : unknown);
  }

  // Datenträger
  const disks = (data && Array.isArray(data.disks)) ? data.disks : [];
  const diskBox = $('sysDisks');
  if (!data) {
    diskBox.innerHTML = '<div class="mut">wird geladen …</div>';
  } else if (!disks.length) {
    diskBox.innerHTML = '<div class="mut">Keine Datenträger gemeldet.</div>';
  } else {
    diskBox.innerHTML = disks.map(diskRow).join('');
  }

  // Lüfter und Temperaturen: echte Sensorwerte vom Sensorhelfer.
  const fans = data && data.fans;
  const temps = data && data.temperatures;
  if (!data) {
    setBigText('sysFansVal', '…', true);
    $('sysFansSub').textContent = 'wird geladen …';
    setBigText('sysTempVal', '…', true);
    $('sysTempSub').textContent = 'wird geladen …';
    if ($('sysFansList')) $('sysFansList').innerHTML = '';
    if ($('sysTempList')) $('sysTempList').innerHTML = '';
  } else {
    renderSensorGroup('sysFansVal', 'sysFansSub', 'sysFansList', fans,
      'Der Agent kann Lüfterdrehzahlen nicht lesen.', 'fans');
    renderSensorGroup('sysTempVal', 'sysTempSub', 'sysTempList', temps,
      'Der Agent kann Temperaturen nicht lesen.', 'temps');
  }
}

let sensorsTimer = null;

function startSensors() {
  if (document.hidden) return;
  // Bei live stehendem SSE kommt der Stand alle 2 s mit: kein 5-s-Timer und
  // kein GET /sensors (nur Fallback ohne SSE).
  if (state.live) {
    stopSensors();
    // Vorhandenen Live-Stand sofort zeigen statt „wird geladen …“.
    if (state.sensors || state.sensorsError) renderSensors();
  } else {
    if (!sensorsTimer) {
      sensorsTimer = window.setInterval(refreshSensors, SENSORS_MS);
    }
    // Einmaliges Nachladen beim Öffnen (schneller erster Stand, ältere Agenten).
    refreshSensors();
  }
}

function stopSensors() {
  if (sensorsTimer) {
    window.clearInterval(sensorsTimer);
    sensorsTimer = null;
  }
}

async function refreshSensors() {
  // Pflichtregel D1: nie im Hintergrund, nie in einem anderen Tab.
  if (document.hidden || state.activeTab !== 'system') return;
  if (!state.connected) {
    state.sensors = null;
    state.sensorsError = 'Keine Verbindung zum Agenten – keine Systemwerte.';
    renderSensors();
    return;
  }
  try {
    state.sensors = await api('/sensors');
    state.sensorsAt = Date.now();
    state.sensorsError = '';
  } catch (error) {
    state.sensors = null;
    state.sensorsError = 'Systemwerte konnten nicht geladen werden: ' + error.message;
  }
  renderSensors();
}

/* ---------------- Warnungen (Phase C) ----------------
   Quelle: GET /warnings; speichern mit POST /warnings (immer der komplette
   Regelsatz). Abgefragt wird nur im Tab „Warnungen“, Takt 30 s = interval_s. */

const WARN_METRIC_SHORT = {
  cpu_percent: 'CPU',
  ram_percent: 'RAM',
  gpu_percent: 'GPU',
  disk_free_percent: 'Frei auf Platte',
};

function warnMetricShort(metric) {
  return WARN_METRIC_SHORT[metric] || String(metric || 'Messwert');
}

/// Kurztext einer Regel, z. B. „> 90,0 % · 30 s“.
function warnRuleText(rule) {
  const op = rule.op === '<' ? '<' : '>';
  const threshold = typeof rule.threshold === 'number' ? num1(rule.threshold) : '–';
  const duration = typeof rule.duration_s === 'number' ? rule.duration_s : 0;
  return op + ' ' + threshold + ' % · ' + duration + ' s';
}

function renderWarnings() {
  if (!$('warnRules')) return;
  // Nur im sichtbaren Warnungen-Tab zeichnen (Aufrufer: render(), Warnungs-Takt).
  if (state.activeTab !== 'warnings') return;
  const signature = JSON.stringify(state.warnings) + '#' + canWrite() + '#' +
    state.warningsError;
  if (signature !== state.warningsSignature) {
    state.warningsSignature = signature;
    renderWarnRules();
    renderWarnActive();
    renderWarnHistory();
  }

  const hint = $('warnRulesHint');
  const data = state.warnings;
  if (state.warningsError) {
    hint.textContent = state.warningsError;
  } else if (!data) {
    hint.textContent = 'Warnungen werden geladen …';
  } else {
    const every = typeof data.interval_s === 'number' ? data.interval_s : WARNINGS_MS / 1000;
    hint.textContent = 'Zuletzt geprüft: ' + (data.checked_at || 'noch nicht') +
      ' · Takt ' + every + ' s';
  }

  $('warnEditor').hidden = !canWrite();
  $('warnFormHint').textContent = canWrite()
    ? 'Höchstens ' + WARN_RULES_MAX +
      ' Regeln. Dauer in Sekunden – mehr als ' + WARN_DURATION_MAX_S +
      ' s lehnt der Agent ab.'
    : 'Diese Sitzung hat nur Lesezugriff.';
}

// Nur nach einem Klick auf einen Warnregel-Schalter: dessen ID, damit der
// Fokus nach dem Neuaufbau in renderWarnRules() wieder dorthin zurueckkehrt.
let pendingWarnFocusId = '';

function renderWarnRules() {
  const box = $('warnRules');
  const data = state.warnings;
  if (!data) {
    pendingWarnFocusId = '';
    box.innerHTML = '<div class="mut">Wird geladen …</div>';
    return;
  }
  const rules = Array.isArray(data.rules) ? data.rules : [];
  if (!rules.length) {
    pendingWarnFocusId = '';
    box.innerHTML = '<div class="mut">Keine Regel angelegt – der Agent warnt dann nie.</div>';
    return;
  }
  const write = canWrite();
  box.innerHTML = rules.map((rule) => {
    const label = (rule.label && String(rule.label).trim()) || warnMetricShort(rule.metric);
    return '<div class="devrow" data-warn="' + esc(rule.id) + '">' +
      '<div class="grow">' + esc(label) +
      '<div class="sub">' + esc(warnMetricShort(rule.metric)) + ' ' +
      esc(warnRuleText(rule)) + '</div></div>' +
      (write
        ? '<button type="button" class="switch" role="switch" aria-checked="' +
          (rule.enabled ? 'true' : 'false') + '" aria-label="Regel „' + esc(label) +
          '“ ein- oder ausschalten" ' +
          'data-warn-toggle="' + esc(rule.id) + '"></button>' +
          '<button type="button" data-warn-remove="' + esc(rule.id) + '">Löschen</button>'
        : '<span class="chip">' + (rule.enabled ? 'an' : 'aus') + '</span>') +
      '</div>';
  }).join('');

  box.querySelectorAll('[data-warn-toggle]').forEach((button) => {
    const rule = rules.find((entry) => entry.id === button.dataset.warnToggle);
    if (!rule) return;
    button.onclick = () => saveWarningRules(rules.map((entry) => entry.id === rule.id
      ? Object.assign({}, entry, { enabled: !rule.enabled })
      : entry), rule.id);
  });
  box.querySelectorAll('[data-warn-remove]').forEach((button) => {
    const rule = rules.find((entry) => entry.id === button.dataset.warnRemove);
    if (!rule) return;
    button.onclick = () => removeWarningRule(rule, rules);
  });

  // Fokus nur zurueckgeben, wenn der Schalter nach dem Neuaufbau noch existiert
  // (nicht beim ersten Laden und nicht, wenn die Regel verschwunden ist).
  if (pendingWarnFocusId) {
    const focusId = pendingWarnFocusId;
    pendingWarnFocusId = '';
    const target = Array.prototype.find.call(box.querySelectorAll('[data-warn-toggle]'),
      (button) => button.dataset.warnToggle === focusId);
    if (target) target.focus({ preventScroll: true });
  }
}

function renderWarnActive() {
  const box = $('warnActive');
  const data = state.warnings;
  if (!data) {
    box.innerHTML = '<div class="mut">Wird geladen …</div>';
    return;
  }
  const list = Array.isArray(data.active) ? data.active : [];
  if (!list.length) {
    box.innerHTML = '<div class="empty-state ok"><strong>Alles im grünen Bereich</strong><span>Keine aktive Warnung.</span></div>';
    return;
  }
  box.innerHTML = list.map((entry) =>
    '<div class="devrow alert-row">' +
    '<span class="dot off" aria-hidden="true"></span>' +
    '<div class="grow"><strong>' + esc(entry.message) + '</strong>' +
    '<div class="sub">seit ' + esc(fmtTime(entry.since_s || 0)) + '</div></div>' +
    '</div>').join('');
}

function renderWarnHistory() {
  const box = $('warnHistory');
  const data = state.warnings;
  if (!data) {
    box.textContent = 'Wird geladen …';
    return;
  }
  const list = Array.isArray(data.triggered) ? data.triggered : [];
  if (!list.length) {
    box.innerHTML = '<div class="empty-state">Noch keine Warnung ausgelöst.</div>';
    return;
  }
  box.innerHTML = list.slice(0, 20).map((entry) => {
    const time = entry.since ? String(entry.since).slice(11, 16) : '–';
    return '<div class="devrow"><span class="lt">' + esc(time) + '</span>' +
      '<div class="grow">' + esc(entry.message) + '</div></div>';
  }).join('');
}

/// Eindeutige, erlaubte Regel-ID aus Messwert und Vergleich (a–z, 0–9, -_).
function nextWarningId(rules, metric, op) {
  const base = metric.replace(/_percent$/, '').replace(/_/g, '-') +
    (op === '<' ? '-low' : '-high');
  const used = rules.map((rule) => rule.id);
  if (used.indexOf(base) < 0) return base;
  for (let i = 2; i < 100; i++) {
    const candidate = base + '-' + i;
    if (candidate.length <= 40 && used.indexOf(candidate) < 0) return candidate;
  }
  return 'regel-' + Date.now().toString(36);
}

/// Speichert den kompletten Regelsatz und lädt danach neu. `focusId` ist die
/// Regel-ID des ausgeloesten Schalters (nur beim Umschalten, nicht beim Anlegen/Loeschen).
async function saveWarningRules(rules, focusId) {
  pendingWarnFocusId = focusId || '';
  if (!guardWrite()) {
    pendingWarnFocusId = '';
    return;
  }
  const button = $('btnAddWarning');
  if (button) button.disabled = true;
  try {
    await api('/warnings', { method: 'POST', body: JSON.stringify({ rules }) });
    clearBanner();
  } catch (error) {
    // 422 vom Agenten (z. B. Dauer zu lang) als Bannertext zeigen.
    showBanner('Warnregeln nicht gespeichert: ' + error.message, 'warn');
  } finally {
    if (button) button.disabled = false;
    await refreshWarnings();
    render();
    // Falls die Liste nicht neu aufgebaut wurde, bleibt der Fokus ohnehin auf
    // dem Schalter; eine uebrige Merk-ID darf nicht in spaetere Ticks wandern.
    pendingWarnFocusId = '';
  }
}

async function addWarningRule() {
  if (!guardWrite()) return;
  const metric = $('warnMetric').value;
  const op = $('warnOp').value === '<' ? '<' : '>';
  const thresholdRaw = $('warnThreshold').value.trim();
  const durationRaw = $('warnDuration').value.trim();
  const threshold = Number(thresholdRaw.replace(',', '.'));
  const duration = parseInt(durationRaw, 10);
  if (!thresholdRaw || !isFinite(threshold) || threshold < 0 || threshold > 100) {
    showBanner('Die Schwelle muss eine Zahl zwischen 0 und 100 sein (Prozent).', 'warn');
    return;
  }
  if (!durationRaw || !isFinite(duration) || duration < 0 || duration > WARN_DURATION_MAX_S) {
    showBanner('Die Dauer muss zwischen 0 und ' + WARN_DURATION_MAX_S + ' Sekunden liegen.', 'warn');
    return;
  }
  const rules = ((state.warnings && state.warnings.rules) || []).slice();
  if (rules.length >= WARN_RULES_MAX) {
    showBanner('Mehr als ' + WARN_RULES_MAX + ' Regeln sind nicht möglich.', 'warn');
    return;
  }
  rules.push({
    id: nextWarningId(rules, metric, op),
    // Leerer Name: der Agent setzt den deutschen Namen zum Messwert ein.
    label: '',
    metric,
    op,
    threshold,
    duration_s: duration,
    enabled: $('warnEnabled').checked,
  });
  await saveWarningRules(rules);
}

async function removeWarningRule(rule, rules) {
  if (!guardWrite()) return;
  const ok = await askConfirm({
    title: 'Warnregel löschen',
    text: 'Regel „' + (rule.label || warnMetricShort(rule.metric)) + '“ (' +
      warnMetricShort(rule.metric) + ' ' + warnRuleText(rule) + ') löschen?',
    ok: 'Löschen',
    danger: true,
  });
  if (!ok) return;
  await saveWarningRules(rules.filter((entry) => entry.id !== rule.id));
}

let warningsTimer = null;

function startWarnings() {
  if (document.hidden) return;
  if (!warningsTimer) warningsTimer = window.setInterval(refreshWarnings, WARNINGS_MS);
  refreshWarnings();
}

function stopWarnings() {
  if (warningsTimer) {
    window.clearInterval(warningsTimer);
    warningsTimer = null;
  }
}

async function refreshWarnings() {
  // Pflichtregel D1: nie im Hintergrund, nie in einem anderen Tab.
  if (document.hidden || state.activeTab !== 'warnings') return;
  if (!state.connected) {
    state.warningsError = 'Keine Verbindung zum Agenten – keine Warnungen.';
    renderWarnings();
    return;
  }
  try {
    state.warnings = await api('/warnings');
    state.warningsError = '';
  } catch (error) {
    state.warningsError = 'Warnungen konnten nicht geladen werden: ' + error.message;
  }
  renderWarnings();
}

/* ---------------- Wake & Auto-Login (ADR-002) ----------------

   Reihenfolge: am laufenden PC „vormerken“ (POST /auto-logon), dann
   herunterfahren, dann per Handy wecken. Windows meldet sich beim naechsten
   Hochfahren genau einmal selbst an (AutoLogonCount = 1) und setzt den
   Zaehler danach zurueck. Umgekehrt geht es nicht: nach dem Wecken ist der
   Agent erst erreichbar, wenn Windows bereits angemeldet ist.

   Das Windows-Kennwort wird nicht gespeichert – es geht einmal per POST an
   den Agenten, der es in eine kurzlebige `.reg` schreibt; der elevated Task
   importiert sie und loescht sie sofort. Darum ist die Bestaetigungs-
   Kopfzeile Pflicht und nicht abschaltbar. */

/// Ist der One-Shot-Auto-Login laut Registry gesetzt?
function autoLogonArmed() {
  return !!(state.autoLogon && state.autoLogon.enabled);
}

function autoLogonFact(label, value) {
  return '<div class="devrow"><div class="grow">' + esc(label) +
    '<div class="sub">' + esc(value) + '</div></div></div>';
}

function renderAutoLogon() {
  const box = $('autoLogonState');
  if (!box) return;
  const data = state.autoLogon;
  const armed = autoLogonArmed();
  const signature = (data ? JSON.stringify(data) : 'null') + '#' +
    state.autoLogonError + '#' + canWrite() + '#' + state.autoLogonHint;
  if (signature !== state.autoLogonSignature) {
    state.autoLogonSignature = signature;
    if (state.autoLogonError) {
      box.textContent = 'Status unbekannt';
      box.className = 'big txt';
    } else if (!data) {
      box.textContent = 'Wird geladen …';
      box.className = 'big txt';
    } else {
      box.textContent = armed ? 'Vorgemerkt' : 'Nicht vorgemerkt';
      box.className = 'big' + (armed ? '' : ' txt');
    }
    $('autoLogonFacts').innerHTML = data ? (
      autoLogonFact('Windows-Benutzer', data.user || '—') +
      autoLogonFact('One-Shot-Zähler', typeof data.auto_logon_count === 'number'
        ? String(data.auto_logon_count)
        : 'nicht gesetzt') +
      autoLogonFact('Import-Task', data.task_ready === false
        ? 'fehlt – unten einmalig als Administrator einrichten'
        : (data.task_ready ? 'bereit' : 'unbekannt (älterer Agent)'))
    ) : '';
    $('autoLogonSub').textContent = state.autoLogonError
      ? state.autoLogonError
      : (armed
        ? 'Der nächste Start meldet sich einmalig selbst an – danach ist wieder der Sperrbildschirm dran.'
        : 'Beim nächsten Start erscheint der normale Sperrbildschirm.');
  }

  $('autoLogonSwitch').setAttribute('aria-checked', armed ? 'true' : 'false');
  $('autoLogonSwitch').disabled = !canWrite();
  $('btnAutoLogonArm').disabled = !canWrite();
  $('btnAutoLogonDisarm').disabled = !canWrite() || !armed;
  const hint = $('autoLogonHint');
  hint.textContent = state.autoLogonHint || (canWrite()
    ? 'Der Windows-Benutzer muss auf diesem PC schon einmal angemeldet gewesen sein. Das Kennwort wird nach dem Import nicht mehr gespeichert.'
    : 'Diese Sitzung hat nur Lesezugriff.');
  hint.className = 'mut' + (state.autoLogonHintError ? ' err' : '');

  // Einmalige Admin-Einrichtung: nur zeigen, wenn der Task wirklich fehlt.
  const setupBox = $('autoLogonSetupBox');
  if (setupBox) {
    const missing = !!(data && data.task_ready === false);
    setupBox.hidden = !missing;
    if (missing) {
      const setupHint = $('autoLogonSetupHint');
      const setupError = $('autoLogonSetupError');
      const button = $('btnAutoLogonSetup');
      if (state.autoLogonSetupError) {
        setupHint.textContent = canWrite()
          ? 'Der Task \\PC Agent WoL fehlt. Einmalig einrichten: Windows zeigt einen UAC-Dialog, in dem du die Administrator-Einrichtung bestaetigst.'
          : 'Der Task \\PC Agent WoL fehlt. Ein Administrator muss ihn am PC ueber diesen Tab einmalig einrichten.';
        setupError.textContent = state.autoLogonSetupMessage;
        setupError.hidden = false;
      } else {
        setupHint.textContent = state.autoLogonSetupMessage || (canWrite()
          ? 'Der Task \\PC Agent WoL fehlt. Einmalig einrichten: Windows zeigt einen UAC-Dialog, in dem du die Administrator-Einrichtung bestaetigst.'
          : 'Der Task \\PC Agent WoL fehlt. Ein Administrator muss ihn am PC ueber diesen Tab einmalig einrichten.');
        setupError.hidden = true;
        setupError.textContent = '';
      }
      button.hidden = !canWrite();
      button.disabled = !canWrite() || state.autoLogonSetupBusy;
      button.textContent = state.autoLogonSetupBusy
        ? 'Warte auf die Windows-Bestaetigung …'
        : 'Einmalig als Administrator einrichten';
    }
  }
}

/// Status aus GET /auto-logon. Lesen ist auch fuer `viewer` erlaubt.
async function refreshAutoLogon() {
  try {
    state.autoLogon = await api('/auto-logon') || null;
    state.autoLogonError = '';
  } catch (error) {
    state.autoLogon = null;
    state.autoLogonError = (error && error.status === 404)
      ? 'Dieser Agent kennt /auto-logon noch nicht (aeltere Version).'
      : 'Status nicht lesbar: ' + (error && error.message ? error.message : 'Netzwerkfehler');
  }
  renderAutoLogon();
}

/// ARM: One-Shot-Auto-Login fuer den naechsten Start setzen. Braucht den
/// laufenden PC; das Kennwort geht einmal ueber die Leitung und wird nicht
/// im Browser gespeichert.
async function armAutoLogon() {
  if (!guardWrite()) return;
  const user = $('autoLogonUser').value.trim();
  const password = $('autoLogonPass').value;
  if (!user || !password) {
    state.autoLogonHint = 'Benutzer und Kennwort sind fuer das Vormerken noetig.';
    state.autoLogonHintError = true;
    renderAutoLogon();
    return;
  }
  const ok = await askConfirm({
    title: 'Auto-Login vormerken',
    text: 'Windows-Kennwort im Klartext per HTTP an den Agenten auf diesem PC senden ' +
      'und den PC beim naechsten Start einmalig automatisch anmelden?\n\n' +
      'Das geht nur lokal am PC ueber localhost (127.0.0.1/::1); Aufrufe aus dem ' +
      'LAN lehnt der Agent ab (403). Die Verbindung ist http ohne TLS – nur auf ' +
      'einem PC nutzen, den du allein nutzt.',
    ok: 'Vormerken',
    danger: true,
  });
  if (!ok) return;
  try {
    const result = await api('/auto-logon', {
      method: 'POST',
      headers: { [AUTOLOGON_ALLOW_HEADER]: '1' },
      body: JSON.stringify({ enabled: true, user: user, password: password }),
    });
    $('autoLogonPass').value = '';
    if (result && result.enabled) {
      state.autoLogonHint = 'Vorgemerkt fuer den naechsten Start – jetzt herunterfahren, spaeter wecken.';
      state.autoLogonHintError = false;
    } else {
      // Der Agent meldet nur dann Erfolg, wenn die Registry-Werte nachweisbar
      // gesetzt sind; ein 200er ohne enabled=true darf nicht als Erfolg gelten.
      state.autoLogonHint = 'Vormerken wurde nicht bestaetigt: Die Auto-Login-Werte stehen nicht in der Registry.';
      state.autoLogonHintError = true;
    }
    clearBanner();
  } catch (error) {
    state.autoLogonHint = 'Vormerken fehlgeschlagen: ' +
      ((error && error.message) || 'unbekannter Fehler');
    state.autoLogonHintError = true;
  }
  await refreshAutoLogon();
}

/// DISARM: Auto-Login aus und das Klartext-Kennwort aus HKLM entfernen.
async function disarmAutoLogon() {
  if (!guardWrite()) return;
  const ok = await askConfirm({
    title: 'Vormerkung aufheben',
    text: 'Auto-Login abschalten und das gespeicherte Windows-Kennwort aus der ' +
      'Registry loeschen?',
    ok: 'Aufheben',
  });
  if (!ok) return;
  try {
    await api('/auto-logon', {
      method: 'POST',
      headers: { [AUTOLOGON_ALLOW_HEADER]: '1' },
      body: JSON.stringify({ enabled: false, user: '', password: '' }),
    });
    state.autoLogonHint = 'Vormerkung aufgehoben, Kennwort aus der Registry entfernt.';
    state.autoLogonHintError = false;
    clearBanner();
  } catch (error) {
    state.autoLogonHint = 'Aufheben fehlgeschlagen: ' +
      ((error && error.message) || 'unbekannter Fehler');
    state.autoLogonHintError = true;
  }
  await refreshAutoLogon();
}

/// Einmalige Einrichtung des Tasks `\PC Agent WoL` per UAC (nur admin,
/// nur lokal). Windows zeigt einen UAC-Dialog; danach wird der Status neu
/// gelesen und task_ready=true angezeigt. Abbruch/Fehler kommen als
/// `detail` in der JSON-Antwort (oder als HTTP-Fehler) und bleiben sichtbar.
async function setupAutoLogonTask() {
  if (!guardWrite() || state.autoLogonSetupBusy) return;
  const ok = await askConfirm({
    title: 'Auto-Login-Einrichtung',
    text: 'Der Task \\PC Agent WoL fuer den Auto-Login-Import wird einmalig mit ' +
      'Administratorrechten angelegt.\n\n' +
      'Gleich erscheint ein UAC-Dialog von Windows. Dort mit „Ja“ bestaetigen ' +
      '(ggf. Admin-Konto und Kennwort eingeben). Bricht du ab, wird nichts ' +
      'angelegt. Das Windows-Kennwort fuer den Auto-Login wird hier nicht abgefragt.',
    ok: 'Einrichten',
  });
  if (!ok) return;
  state.autoLogonSetupBusy = true;
  state.autoLogonSetupMessage = 'Warte auf die Windows-Bestaetigung …';
  state.autoLogonSetupError = false;
  renderAutoLogon();
  try {
    const result = await api('/auto-logon/setup-task', { method: 'POST' });
    const detail = (result && result.detail) ? result.detail : '';
    if (result && result.ok) {
      state.autoLogonSetupMessage = '';
      state.autoLogonSetupError = false;
      state.autoLogonHint = detail || 'Einmalige Einrichtung abgeschlossen – der Import-Task ist bereit.';
      state.autoLogonHintError = false;
      clearBanner();
    } else {
      state.autoLogonSetupMessage = detail || 'Einrichtung nicht abgeschlossen.';
      state.autoLogonSetupError = true;
    }
  } catch (error) {
    state.autoLogonSetupMessage = 'Einrichtung fehlgeschlagen: ' +
      ((error && error.message) || 'unbekannter Fehler');
    state.autoLogonSetupError = true;
  } finally {
    state.autoLogonSetupBusy = false;
  }
  await refreshAutoLogon();
}

/* ---------------- Apps & Autostart fuer die Kill-Liste (Spiel-Optimierung) ----------------
   Der Scan laeuft nur, solange die Spiel-Optimierung (Detailansicht im Plugins-Tab)
   sichtbar ist. Die Listen sind Auswahlhilfen fuer die Kill-Liste: „Hinzufuegen“
   uebernimmt den Prozess in `game-config.kill_list`. */

let gameAppsTimer = null;

function gameAppsVisible() {
  return !document.hidden && state.activeTab === 'plugins' &&
    !!state.pluginDetail && state.pluginDetail.kind === 'game';
}

function stopGameApps() {
  if (gameAppsTimer) {
    window.clearInterval(gameAppsTimer);
    gameAppsTimer = null;
  }
}

function syncGameAppsPolling() {
  if (!gameAppsVisible()) {
    stopGameApps();
    return;
  }
  if (!gameAppsTimer) gameAppsTimer = window.setInterval(refreshGameApps, APPS_MS);
}

async function refreshGameApps() {
  if (!gameAppsVisible()) return;
  if (!state.connected) {
    state.appsRunning = [];
    state.appsAutostart = [];
    state.appsScannedAt = '';
    state.appsError = 'Keine Verbindung zum Agenten – kein App-Scan.';
    state.appsLoaded = true;
    renderGameApps();
    return;
  }
  try {
    const data = await api('/apps/data');
    state.appsRunning = Array.isArray(data.running) ? data.running : [];
    state.appsAutostart = Array.isArray(data.autostart) ? data.autostart : [];
    state.appsScannedAt = data.scanned_at || '';
    state.appsError = '';
  } catch (error) {
    state.appsError = error && error.status === 404
      ? 'Der Agent kennt den App-Scanner noch nicht (Update nötig).'
      : 'App-Scan fehlgeschlagen: ' + ((error && error.message) || 'Fehler');
  }
  state.appsLoaded = true;
  renderGameApps();
}

function appExeName(app) {
  const name = String((app && app.name) || '').trim();
  if (!name) return '';
  return /\.exe$/i.test(name) ? name : name + '.exe';
}

function renderGameApps() {
  if (!gameAppsVisible()) return;
  const hint = $('killAppsHint');
  const list = $('killRunningApps');
  const autoHint = $('killAutostartHint');
  const autoList = $('killAutostartList');
  if (!hint || !list || !autoHint || !autoList) return;
  const killList = gameConfigOrEmpty().kill_list;
  const signature = JSON.stringify([
    state.appsRunning, state.appsAutostart, state.appsScannedAt,
    state.appsLoaded, state.appsError, state.appsQuery, killList, canWrite(),
  ]);
  if (signature === state.gameAppsSignature) return;
  state.gameAppsSignature = signature;

  if (state.appsError) {
    hint.textContent = state.appsError;
    autoHint.textContent = state.appsError;
    list.innerHTML = '';
    autoList.innerHTML = '';
    return;
  }
  if (!state.appsLoaded) {
    hint.textContent = 'Apps werden geladen …';
    autoHint.textContent = 'Autostart wird geladen …';
    return;
  }
  const write = canWrite();
  const query = state.appsQuery.trim().toLowerCase();
  const pickable = state.appsRunning.filter((app) => app.risk !== 'risky');
  const visible = pickable.filter((app) => {
    if (!query) return true;
    const titles = Array.isArray(app.titles) ? app.titles : [];
    return String(app.name || '').toLowerCase().indexOf(query) >= 0 ||
      titles.some((title) => String(title).toLowerCase().indexOf(query) >= 0);
  });
  const selectedRunning = pickable.filter(
    (app) => killContains(killList, appExeName(app))).length;
  hint.textContent = pickable.length + ' Apps · ' + selectedRunning +
    ' in der Kill-Liste' +
    (visible.length !== pickable.length ? ' · ' + visible.length + ' angezeigt' : '') +
    (state.appsScannedAt ? ' · Stand ' + state.appsScannedAt : '') +
    ' · riskante Apps in der Prozess-Übersicht · Takt 5 s, solange offen.';
  if (!visible.length) {
    list.innerHTML = '<div class="mut">Keine laufende App passt zur Suche.</div>';
  } else {
    list.innerHTML = visible.map((app) => {
      const exe = appExeName(app);
      const selected = killContains(killList, exe);
      const titles = Array.isArray(app.titles) ? app.titles : [];
      const sub = (titles.length ? 'Fenster: ' + esc(titles.join(' | ')) : 'Hintergrund') +
        ' · ' + esc((Number(app.ram_mb) || 0).toLocaleString('de-DE')) + ' MB';
      let action = '';
      if (write) {
        action = selected
          ? '<button type="button" data-kill-remove="' + esc(exe) + '">Entfernen</button>'
          : '<button type="button" data-kill-add="' + esc(exe) + '">Hinzufügen</button>';
      } else if (selected) {
        action = '<span class="chip">in Kill-Liste</span>';
      }
      return '<div class="devrow">' +
        '<span class="dot ' + (selected ? 'ok' : '') + '" aria-hidden="true"></span>' +
        '<div class="grow wrap">' + esc(app.name || 'Unbekannt') +
        '<div class="sub">' + sub + '</div></div>' + action + '</div>';
    }).join('');
  }
  const visibleAuto = state.appsAutostart.filter((entry) => {
    if (!query) return true;
    return String(entry.name || '').toLowerCase().indexOf(query) >= 0 ||
      String(entry.command || '').toLowerCase().indexOf(query) >= 0;
  });
  const active = state.appsAutostart.filter((entry) => entry.enabled !== false).length;
  autoHint.textContent = state.appsAutostart.length + ' Autostart-Einträge · ' +
    active + ' aktiv, ' + (state.appsAutostart.length - active) + ' deaktiviert' +
    (visibleAuto.length !== state.appsAutostart.length ? ' · ' + visibleAuto.length + ' angezeigt' : '');
  if (!visibleAuto.length) {
    autoList.innerHTML = '<div class="mut">Kein Autostart-Eintrag passt zur Suche.</div>';
  } else {
    autoList.innerHTML = visibleAuto.map((entry) => {
      const enabled = entry.enabled !== false;
      const processName = String(entry.process || '').trim();
      const selected = processName !== '' && killContains(killList, processName);
      let action = '';
      if (!processName) {
        action = '<span class="chip">nur Info</span>';
      } else if (write) {
        action = selected
          ? '<button type="button" data-kill-remove="' + esc(processName) + '">Entfernen</button>'
          : '<button type="button" data-kill-add="' + esc(processName) + '">Hinzufügen</button>';
      } else if (selected) {
        action = '<span class="chip">in Kill-Liste</span>';
      }
      return '<div class="devrow">' +
        '<span class="dot ' + (enabled ? 'ok' : '') + '" aria-hidden="true"></span>' +
        '<div class="grow wrap">' + esc(entry.name || 'Eintrag') +
        '<div class="sub">' + esc(entry.location || '') +
        (enabled ? '' : ' · deaktiviert') +
        (processName ? ' · Prozess: ' + esc(processName) : '') +
        '<br>' + esc(entry.command || '') + '</div></div>' + action + '</div>';
    }).join('');
  }
}

/* ---------------- Tab-Wechsel steuert die Tab-Abfragen ---------------- */

/// Startet/stoppt die Abfragen, die nur zum offenen Tab gehören (Regel D1).
function syncTabPolling() {
  const tab = state.activeTab;
  if (tab === 'system') startSensors();
  else stopSensors();
  syncGameAppsPolling();
  if (tab === 'warnings') startWarnings();
  else stopWarnings();
  // Plugins: Ausgabe-Takt nur bei offener Detailansicht (3 s), sonst gar nichts.
  syncPluginDetailPolling();
  // Uebersicht/PC-Apps: Spiel-Optimierung und Spieleliste gehoeren zu diesen Tabs.
  if (tab === 'overview' || tab === 'plugins') {
    refreshPlugin().then(renderPlugin);
    refreshGames().then(render);
  }
  // Routinen: Vorlagen, Plugin-Auswahl und Liste beim Oeffnen nachladen.
  if (tab === 'routines') {
    loadRoutineTemplates();
    renderRoutinePluginOptions();
    refreshRoutines().then(renderRoutines);
  }
  // Log (Phase W2): Ereignisse und Logdatei nur beim offenen Log-Tab, kein Takt.
  if (tab === 'log') refreshLogTab();
  // Wake & Auto-Login (ADR-002): Status nur beim offenen Tab lesen, kein Takt.
  if (tab === 'wake') refreshAutoLogon();
  // Einstellungen: Benutzerliste, Setup-Status und Listener-Karte nur hier.
  if (tab === 'settings') {
    loadListenerSettings();
    refreshSetupStatus();
    refreshUsers().then(renderUsers);
  }
}

function selectTab(tab) {
  // Beim Verlassen der Einstellungen Login-QR und Passwortfeld leeren.
  if (state.activeTab === 'settings' && tab !== 'settings') hidePhoneQr(true);
  state.activeTab = tab;
  $('mobileTab').value = tab;
  document.querySelectorAll('.tab').forEach((button) => {
    const on = button.dataset.tab === tab;
    button.classList.toggle('on', on);
    button.setAttribute('aria-selected', on ? 'true' : 'false');
    // In der schmalen, horizontal scrollenden Leiste den aktiven Tab zeigen.
    if (on) $('heading').textContent = button.textContent;
    if (on && button.scrollIntoView) button.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  });
  document.querySelectorAll('[data-tab]').forEach((el) => {
    if (el.classList.contains('tab')) return;
    el.hidden = el.dataset.tab !== tab;
  });
  // Beide Plugin-Kacheln tragen data-tab="plugins" – die Detailansicht
  // übersteuert das Raster, sobald sie offen ist.
  applyPluginDetailVisibility();
  try { localStorage.setItem('pcTab', tab); } catch (e) { /* privater Modus */ }
  window.scrollTo(0, 0);
  // Beim Wechsel sofort den neuen Tab aus den vorhandenen Daten zeichnen.
  render();
  syncTabPolling();
}

/* ---------------- Aktionen ---------------- */

async function runAction(action) {
  if (state.busy) return;
  if (!guardWrite()) return;
  state.busy = true;
  renderPlugin();
  try {
    const keepBanner = await action();
    if (keepBanner !== false) clearBanner();
  } catch (error) {
    if (error && error.status && error.status !== 401) {
      showBanner('Aktion fehlgeschlagen: ' + error.message, 'warn');
    } else {
      showBanner(connectionError(error));
    }
  } finally {
    state.busy = false;
    await tick();
    // Nach einer Aktion den Verlauf nachziehen – nur wenn der Log-Tab offen ist.
    refreshLogTab();
  }
}

async function shutdownNow(seconds) {
  const ok = await askConfirm({
    title: 'Herunterfahren',
    text: 'PC in ' + seconds + ' Sekunden herunterfahren?',
    ok: 'Herunterfahren',
    danger: true,
  });
  if (!ok) return;
  await api('/shutdown?delay=' + seconds, { method: 'POST' });
  state.pendingTotal = seconds;
  state.timerSignature = '';
}

async function hibernate() {
  const ok = await askConfirm({
    title: 'Ruhezustand',
    text: 'PC jetzt in den Ruhezustand versetzen?',
    ok: 'Ruhezustand',
    danger: true,
  });
  if (!ok) return;
  await api('/hibernate', { method: 'POST' });
}

async function abortShutdown() {
  await api('/abort', { method: 'POST' });
  state.pendingTotal = null;
  state.timerSignature = '';
}

async function scheduleShutdown(seconds) {
  if (!seconds) return;
  await api('/shutdown?delay=' + seconds, { method: 'POST' });
  state.pendingTotal = seconds;
  state.timerSignature = '';
}

/* ---------------- Energieplaene (auch eigene) ---------------- */

let plansSignature = '';

/// Anzeigename: eingebaute Plaene fest, eigene Plaene mit Namen vom Agenten.
function planLabelFor(id) {
  if (PLANS[id]) return PLANS[id];
  const wanted = String(id || '').toLowerCase();
  const plan = (state.powerPlans || []).find((item) =>
    String(item.guid || '').toLowerCase() === wanted);
  if (plan && plan.name) return plan.name;
  if (state.status && state.status.power_plan === id && state.status.power_plan_name) {
    return state.status.power_plan_name;
  }
  return id || '';
}

/// Plaene fuer die Oberflaeche: zuerst die Serverliste, sonst die drei Standardplaene.
function availablePlans() {
  if (Array.isArray(state.powerPlans) && state.powerPlans.length) {
    return state.powerPlans.map((plan) => {
      const key = plan.key || '';
      const guid = String(plan.guid || '').toLowerCase();
      return {
        value: key || guid,
        guid,
        label: key ? (PLANS[key] || plan.name || key) : (plan.name || guid),
        custom: !key,
      };
    });
  }
  return ['high', 'balanced', 'saver'].map((key) => ({
    value: key, guid: '', label: PLANS[key], custom: false,
  }));
}

function renderPlans() {
  const box = $('plans');
  if (!box) return;
  const plans = availablePlans();
  const signature = plans.map((plan) => plan.value + '|' + plan.label).join(',') +
    '|' + (canWrite() ? '1' : '0');
  if (signature !== plansSignature) {
    plansSignature = signature;
    box.innerHTML = plans.map((plan) =>
      '<button type="button" class="plan" data-plan="' + esc(plan.value) + '">' + esc(plan.label) + '</button>'
    ).join('') +
      '<button type="button" class="plan-create" data-plan-create="1">+ Eigenen Plan erstellen</button>';
  }
  const status = state.status;
  box.querySelectorAll('button[data-plan]').forEach((button) => {
    const active = !!status && button.dataset.plan === status.power_plan;
    button.classList.toggle('on', active);
    button.setAttribute('aria-pressed', String(active));
    button.disabled = !canWrite();
  });
  const create = box.querySelector('button[data-plan-create]');
  if (create) create.disabled = !canWrite();
}

async function loadPowerPlans() {
  if (state.plansLoading) return;
  state.plansLoading = true;
  try {
    const data = await api('/power-plans');
    state.powerPlans = Array.isArray(data && data.plans) ? data.plans : [];
    state.plansUnsupported = false;
  } catch (error) {
    // Alte Agenten kennen /power-plans nicht: Standardplaene bleiben sichtbar.
    if (error && error.status === 404) state.plansUnsupported = true;
  } finally {
    state.plansLoading = false;
    render();
  }
}

function openPlanDialog() {
  if (!guardWrite()) return;
  const dialog = $('planDialog');
  if (!dialog || typeof dialog.showModal !== 'function') return;
  const plans = availablePlans();
  const baseSelect = $('planDlgBase');
  baseSelect.innerHTML = plans.map((plan) =>
    '<option value="' + esc(plan.guid || plan.value) + '">' + esc(plan.label) + '</option>'
  ).join('');
  const active = state.status && plans.find((plan) => plan.value === state.status.power_plan);
  const fallback = plans[0];
  if (active || fallback) baseSelect.value = (active || fallback).guid || (active || fallback).value;
  $('planDlgName').value = '';
  $('planDlgMsg').hidden = true;
  $('planDlgMsg').textContent = '';
  $('planDlgOk').disabled = false;
  dialog.showModal();
  $('planDlgName').focus();
}

async function submitPlanDialog() {
  const dialog = $('planDialog');
  const nameInput = $('planDlgName');
  const message = $('planDlgMsg');
  const name = nameInput.value.trim();
  if (!name) {
    message.textContent = 'Bitte einen Namen angeben.';
    message.hidden = false;
    nameInput.focus();
    return;
  }
  const okButton = $('planDlgOk');
  okButton.disabled = true;
  try {
    await api('/power-plan/create', {
      method: 'POST',
      body: JSON.stringify({ name, base: $('planDlgBase').value }),
    });
    dialog.close();
    showBanner('Energieplan „' + name + '“ erstellt.', 'ok');
    plansSignature = '';
    await loadPowerPlans();
    await tick();
  } catch (error) {
    const detail = error && error.message ? error.message : 'unbekannter Fehler';
    message.textContent = 'Erstellen fehlgeschlagen: ' + detail;
    message.hidden = false;
  } finally {
    okButton.disabled = false;
  }
}

async function setPlan(plan) {
  await api('/power-plan?name=' + encodeURIComponent(plan), { method: 'POST' });
}

async function wake() {
  // Ohne MAC-Parameter: der Agent nimmt die eingerichtete Adresse aus device.json.
  await api('/wake', { method: 'POST' });
}

async function optimizeSelected() {
  const exe = state.selectedGame;
  if (!exe) return;
  const confirmed = await confirmedProcesses();
  if (confirmed === null) return;
  await api('/plugins/game-optimizer/start?game=' + encodeURIComponent(exe) + '&confirmed=' + confirmed, { method: 'POST' });
}

async function autoOptimize() {
  const confirmed = await confirmedProcesses();
  if (confirmed === null) return;
  await api('/plugins/game-optimizer/start?auto=1&confirmed=' + confirmed, { method: 'POST' });
}

async function stopOptimize() {
  await api('/plugins/game-optimizer/stop', { method: 'POST' });
}

async function scanGames() {
  await api('/games/scan', { method: 'POST' });
  await refreshGames();
}

async function cleanMemory() {
  const ok = await askConfirm({
    title: 'RAM bereinigen',
    text: 'Arbeitsspeicher bereinigen?\n\n' +
      'Dies trimmt Working Sets, leert System-Caches, Modified Page List, ' +
      'Standby-Liste (Admin), Registry Cache (Win 8.1+) und mehr.',
    ok: 'Bereinigen',
    danger: false,
  });
  if (!ok) return;
  // Optional: Browser-Benachrichtigung direkt in der Nutzer-Geste anfragen.
  if ('Notification' in window && Notification.permission === 'default') {
    try {
      Notification.requestPermission().catch(() => {});
    } catch (error) {
      // Benachrichtigung ist optional; der Banner unten reicht als Rueckmeldung.
    }
  }
  const result = await api('/clean-memory', { method: 'POST' });
  await refreshMetrics();
  const before = Number(result && result.before_used_mb);
  const after = Number(result && result.used_mb);
  const hasNumbers = Number.isFinite(before) && Number.isFinite(after);
  const freed = result && typeof result.freed_mb === 'number'
    ? Math.max(0, result.freed_mb)
    : (hasNumbers ? Math.max(0, before - after) : 0);
  const message = hasNumbers
    ? 'RAM bereinigt: ' + memoryAmount(freed) + ' freigegeben (' +
      memoryAmount(before) + ' → ' + memoryAmount(after) + ' belegt)'
    : 'RAM bereinigt.';
  showBanner(message, 'ok');
  window.setTimeout(() => {
    const banner = $('banner');
    if (banner && !banner.hidden && banner.textContent === message) clearBanner();
  }, 10000);
  notifyRamCleaned(message);
  // Banner stehen lassen: runAction wuerde ihn direkt nach der Aktion leeren.
  return false;
}

/// RAM-Menge deutsch formatieren: unter 1 GB in MB, sonst in GB mit Komma.
function memoryAmount(mb) {
  const value = Number(mb) || 0;
  if (value >= 1024) return num1(value / 1024) + ' GB';
  return Math.round(value) + ' MB';
}

/// Zusaetzliche Browser-Benachrichtigung, falls der Nutzer sie erlaubt hat.
function notifyRamCleaned(message) {
  if (!('Notification' in window) || Notification.permission !== 'granted') return;
  try {
    new Notification('PC Steuerung – RAM bereinigt', { body: message });
  } catch (error) {
    // Banner bleibt als Rueckmeldung sichtbar.
  }
}

/* ---------------- Daten holen ---------------- */

/// CPU-/RAM-Verlauf fortschreiben (Polling und SSE-Rundruf nutzen dieselbe Liste).
function recordMetrics(data) {
  if (!data) return;
  if (typeof data.cpu_percent === 'number') {
    state.cpuHistory.push(data.cpu_percent);
    if (state.cpuHistory.length > 30) state.cpuHistory.shift();
  }
  if (typeof data.ram_percent === 'number') {
    state.ramHistory.push(data.ram_percent);
    if (state.ramHistory.length > 30) state.ramHistory.shift();
  }
}

async function refreshMetrics() {
  if (!state.connected) {
    state.metrics = null;
    return;
  }
  try {
    const data = await api('/metrics');
    state.metrics = data;
    recordMetrics(data);
  } catch (error) {
    state.metrics = null;
  }
}

async function refreshPlugin() {
  if (!state.connected) {
    state.plugin = null;
    state.plugins = [];
    return;
  }
  try {
    const data = await api('/plugins');
    state.plugins = data.plugins || [];
    state.plugin = state.plugins.find((item) => item.id === 'game-optimizer') || null;
  } catch (error) {
    // Anzeige bleibt stehen; der nächste Durchlauf versucht es erneut.
  }
}

async function refreshGames() {
  if (!state.connected) return;
  try {
    const data = await api('/games');
    state.games = data.games || [];
    state.scannedAt = data.scanned_at || null;
  } catch (error) {
    // egal – Liste bleibt
  }
}

/* ---- Logdatei: Aufbewahrung und Laden (nur im offenen Log-Tab) ---- */

/// Gespeicherte Zeilenzahl (localStorage `pcLogLines`), Standard 200.
function currentLogLines() {
  let stored = null;
  try { stored = localStorage.getItem(LOG_LINES_KEY); } catch (e) { stored = null; }
  const value = Number(stored);
  return LOG_LINES_CHOICES.indexOf(value) >= 0 ? value : LOG_LINES_DEFAULT;
}

/// Auswahl im Feld „200/500/1000 Zeilen“ übernehmen und sofort nachladen.
function setLogLines(raw) {
  const value = Number(raw);
  const lines = LOG_LINES_CHOICES.indexOf(value) >= 0 ? value : LOG_LINES_DEFAULT;
  try { localStorage.setItem(LOG_LINES_KEY, String(lines)); } catch (e) { /* privater Modus */ }
  const select = $('logLines');
  if (select) select.value = String(lines);
  refreshLogTab();
}

/// Ereignisse und Logdatei nachladen – nur im aktiven Log-Tab (Regel D1).
async function refreshLogTab() {
  if (document.hidden || state.activeTab !== 'log') return;
  if (!state.connected) {
    const fileBox = $('fileLog');
    if (fileBox) fileBox.textContent = 'Keine Verbindung zum Agenten – kein Verlauf.';
    return;
  }
  try {
    state.events = (await api('/events')).events || [];
  } catch (error) {
    // Liste bleibt stehen; die Logdatei wird trotzdem versucht.
  }
  renderEvents();
  await refreshLog();
}

async function refreshLog() {
  // Pflichtregel D1: nie im Hintergrund, nie in einem anderen Tab.
  if (document.hidden || state.activeTab !== 'log') return;
  const box = $('fileLog');
  if (!box) return;
  if (!state.connected) {
    box.textContent = 'Keine Verbindung zum Agenten – kein Verlauf.';
    return;
  }
  try {
    const text = await api('/log?lines=' + currentLogLines());
    box.textContent = (text || '').trim() || 'noch keine Einträge';
  } catch (error) {
    box.textContent = 'Log konnte nicht geladen werden: ' + error.message;
  }
}

/* ---------------- Polling (Fallback, pausiert im Hintergrund) ---------------- */

let pollTimer = null;

function startPolling() {
  if (!pollTimer) pollTimer = window.setInterval(tick, POLL_MS);
}

function stopPolling() {
  if (pollTimer) {
    window.clearInterval(pollTimer);
    pollTimer = null;
  }
}

async function tick() {
  if (document.hidden) return;

  try {
    const status = await api('/status');
    state.status = status;
    // Rolle kommt nur bei /status mit (SSE-Rundrufe sind rollen-neutral).
    state.role = status.role === 'viewer' ? 'viewer' : 'admin';
    if (Array.isArray(status.cors_origins)) state.corsOrigins = status.cors_origins;
    state.connected = true;
    if (state.powerPlans === null && !state.plansUnsupported) loadPowerPlans();
  } catch (error) {
    state.connected = false;
    state.status = null;
    state.metrics = null;
    showBanner(connectionError(error));
  }

  if (state.connected) {
    await refreshMetrics();
    // Ereignisse (`/events`) werden nur im Log-Tab geladen – refreshLogTab().
  }

  render();
}

/* ---------------- Langsame Abfragen (Spiele, Log, Benutzer) ---------------- */

let slowTimer = null;

function startSlow() {
  if (!slowTimer) slowTimer = window.setInterval(slowTick, SLOW_MS);
}

async function slowTick() {
  if (document.hidden || !state.connected) return;
  state.slowTicks += 1;
  const tab = state.activeTab;
  // Nur laden, was der offene Tab braucht (Regel D1); beim Tab-Wechsel
  // laden syncTabPolling()/selectTab() die jeweiligen Daten sofort nach.
  if (tab === 'overview' || tab === 'plugins') {
    await refreshPlugin();
    if (state.slowTicks % 2 === 0) await refreshGames();
  }
  if (state.slowTicks % 2 === 0) {
    if (tab === 'routines') await refreshRoutines();
    if (tab === 'settings') await refreshUsers();
  }
  if (state.slowTicks % 3 === 0) {
    // Geraetestatus fuer die Geraeteliste (Einstellungen/Kopfzeile).
    await refreshDeviceStatus();
  }
  render();
}

/* ---------------- Live-Updates (SSE) ---------------- */

let eventSource = null;
let liveWatchdog = null;
let lastLiveAt = 0;

function stopLive() {
  if (eventSource) {
    eventSource.close();
    eventSource = null;
  }
  if (liveWatchdog) {
    window.clearInterval(liveWatchdog);
    liveWatchdog = null;
  }
  state.live = false;
  // Ohne SSE (falls Detail sichtbar) auf den 3-s-Fallback wechseln.
  syncPluginDetailPolling();
  // Ohne SSE fällt der offene Tab „Systemwerte“ auf den 5-s-Takt zurück.
  if (!document.hidden && state.activeTab === 'system') startSensors();
}

function applyState(payload) {
  if (!payload) return;
  const wasOffline = !state.connected;
  if (payload.status) {
    state.status = payload.status;
    if (Array.isArray(payload.status.cors_origins)) state.corsOrigins = payload.status.cors_origins;
    state.connected = true;
  }
  if (state.connected && state.powerPlans === null && !state.plansUnsupported) loadPowerPlans();
  if (payload.metrics) {
    state.metrics = payload.metrics;
    recordMetrics(payload.metrics);
  }
  // Systemwerte reisen im SSE-Stand mit; nur echte Werte übernehmen
  // (bei fehlgeschlagener Sensor-Lesung liefert der Agent `sensors: null`).
  if ('sensors' in payload) {
    if (payload.sensors) {
      state.sensors = payload.sensors;
      state.sensorsAt = Date.now();
      state.sensorsError = '';
    } else if (payload.sensors === null) {
      // Fehlgeschlagene Sensor-Lesung im Agenten: alte Werte nicht weiter
      // als „Live“ anzeigen.
      state.sensors = null;
      state.sensorsAt = Date.now();
      state.sensorsError = 'Systemwerte konnten nicht gelesen werden (Agent meldet keine Sensorwerte).';
      renderSensors();
    }
  }
  if (Array.isArray(payload.events)) state.events = payload.events;
  // Nur Verbindungsfehler verschwinden automatisch; Warnungen bleiben stehen.
  if (wasOffline && state.connected) clearBanner();
  // render() zeichnet auch die Sensoren; renderSensors() achtet selbst auf
  // Regel D1 (nur sichtbarer Tab „Systemwerte“).
  render();
}

function pushEvent(entry) {
  if (!entry || !entry.time) return;
  const exists = state.events.some((event) => event.time === entry.time &&
    event.action === entry.action && event.detail === entry.detail);
  if (!exists) state.events = [entry].concat(state.events).slice(0, 50);
  renderEvents();
  // Routinen sofort nachziehen, damit „letzter Lauf“ ohne 10-s-Takt stimmt.
  if (entry.action === 'routine') {
    refreshRoutines().then(renderRoutines);
  }
}

function startLive() {
  stopLive();
  // SSE nur zum eigenen Agenten: EventSource kann bei fremden Origins keine
  // Basic-Auth-Anmeldung mitschicken – dort bleibt das Polling.
  if (!isOwnOrigin() || typeof EventSource === 'undefined') {
    startPolling();
    return;
  }
  const source = new EventSource(apiUrl('/events/stream'));
  eventSource = source;

  source.addEventListener('state', (event) => {
    lastLiveAt = Date.now();
    state.live = true;
    stopPolling();
    // SSE liefert die Systemwerte mit: 5-s-Fallback-Timer stoppen, Daten bleiben.
    stopSensors();
    // SSE ist live: den 3-s-Fallback fuer die Plugin-Ausgabe stoppen.
    syncPluginDetailPolling();
    try {
      applyState(JSON.parse(event.data));
    } catch (error) {
      // kaputte Nachricht: ignorieren, naechste kommt in 2 s
    }
  });

  source.addEventListener('event', (event) => {
    try {
      pushEvent(JSON.parse(event.data));
    } catch (error) {
      // egal
    }
  });

  source.addEventListener('plugin-output', (event) => {
    let data;
    try {
      data = JSON.parse(event.data);
    } catch (error) {
      // kaputte Nachricht: ignorieren
      return;
    }
    if (!data || !state.pluginDetail || state.pluginDetail.kind !== 'plugin' ||
        state.pluginDetail.id !== data.id) {
      return;
    }
    state.pluginOutput = typeof data.output === 'string'
      ? data.output
      : String(data.output || '');
    state.pluginOutputError = '';
    // Regel D1: nie im Hintergrund / fremden Tab rendern.
    if (!document.hidden && state.activeTab === 'plugins') renderPluginOutput();
  });

  source.onerror = () => {
    // EventSource verbindet selbst neu; bis dahin pollt die Oberflaeche.
    state.live = false;
    render();
    startPolling();
    // Falls die Plugin-Detailansicht offen ist: 3-s-Fallback starten.
    syncPluginDetailPolling();
    // SSE weg: im sichtbaren Tab „Systemwerte“ wieder alle 5 s abfragen.
    if (!document.hidden && state.activeTab === 'system') startSensors();
  };

  liveWatchdog = window.setInterval(() => {
    if (!state.live) return;
    if (Date.now() - lastLiveAt > LIVE_TIMEOUT_MS) {
      stopLive();
      startLive();
    }
  }, 4000);
}

/* ---------------- Geräteliste (localStorage) ---------------- */

function storedBase() {
  const stored = normalizeBase(localStorage.getItem(ACTIVE_DEVICE_KEY) || '');
  return stored || location.origin;
}

function loadDevices() {
  try {
    const list = JSON.parse(localStorage.getItem(DEVICES_KEY) || '[]');
    state.devices = Array.isArray(list)
      ? list.filter((device) => device && typeof device.url === 'string')
      : [];
  } catch (error) {
    state.devices = [];
  }
}

function saveDevices() {
  localStorage.setItem(DEVICES_KEY, JSON.stringify(state.devices));
}

function deviceEntries() {
  const entries = [{ url: location.origin, label: 'Dieser PC', own: true }];
  state.devices.forEach((device) => {
    const url = normalizeBase(device.url);
    if (!url || url === location.origin) return;
    entries.push({
      url,
      label: device.label || url.replace(/^https?:\/\//, ''),
      own: false,
    });
  });
  return entries;
}

function renderDevices() {
  const box = $('deviceList');
  if (!box) return;
  const entries = deviceEntries();
  const signature = entries.map((entry) => entry.url + entry.label).join('|') +
    '#' + state.base + '#' + state.connected + '#' + JSON.stringify(state.deviceStatus);

  if (signature !== state.deviceSignature) {
    state.deviceSignature = signature;
    box.innerHTML = entries.map((entry) => {
      const active = entry.url === state.base;
      const known = entry.url === state.base ? state.connected : state.deviceStatus[entry.url];
      const dot = known === true ? 'ok' : (known === false ? 'off' : '');
      const label = entry.url === state.base && state.status && state.status.device_name
        ? state.status.device_name
        : entry.label;
      return '<div class="devrow" data-url="' + esc(entry.url) + '">' +
        '<span class="dot ' + dot + '" aria-hidden="true"></span>' +
        '<div class="grow">' + esc(label) +
        '<div class="sub">' + esc(entry.url.replace(/^https?:\/\//, '')) + '</div></div>' +
        (active ? '<span class="chip">aktiv</span>'
          : '<button type="button" data-act="use">Wechseln</button>') +
        (!entry.own && !active ? '<button type="button" data-act="remove">Entfernen</button>' : '') +
        '</div>';
    }).join('');
    box.querySelectorAll('.devrow').forEach((row) => {
      const use = row.querySelector('[data-act="use"]');
      if (use) use.onclick = () => switchDevice(row.dataset.url);
      const remove = row.querySelector('[data-act="remove"]');
      if (remove) remove.onclick = () => removeDevice(row.dataset.url);
    });
  }

  const hint = $('deviceHint');
  if (hint) {
    hint.textContent = state.corsOrigins && state.corsOrigins.length
      ? 'Dieser Agent erlaubt fremde Seiten von: ' + state.corsOrigins.join(', ')
      : 'Dieser Agent erlaubt keine fremden Seiten (PC_AGENT_CORS ist leer).';
  }
}

async function checkDevice(url) {
  const controller = typeof AbortController !== 'undefined' ? new AbortController() : null;
  const timer = controller ? window.setTimeout(() => controller.abort(), 2500) : null;
  try {
    const response = await fetch(url.replace(/\/+$/, '') + '/status', {
      cache: 'no-store',
      credentials: url === location.origin ? 'same-origin' : 'include',
      signal: controller ? controller.signal : undefined,
    });
    return response.ok;
  } catch (error) {
    return false;
  } finally {
    if (timer) window.clearTimeout(timer);
  }
}

async function refreshDeviceStatus() {
  const entries = deviceEntries().filter((entry) => entry.url !== state.base);
  for (const entry of entries) {
    state.deviceStatus[entry.url] = await checkDevice(entry.url);
  }
  state.deviceSignature = '';
  renderDevices();
}

function addDevice() {
  const url = normalizeBase($('deviceUrl').value);
  const label = $('deviceLabel').value.trim();
  if (!url) {
    $('deviceHint').textContent = 'Bitte eine Adresse angeben, z. B. http://192.168.1.20:' + (location.port || '47821');
    return;
  }
  if (url !== location.origin) {
    const existing = state.devices.find((device) => normalizeBase(device.url) === url);
    if (existing) existing.label = label || existing.label || '';
    else state.devices.push({ url, label });
    saveDevices();
  }
  $('deviceUrl').value = '';
  $('deviceLabel').value = '';
  state.deviceSignature = '';
  refreshDeviceStatus();
}

function removeDevice(url) {
  state.devices = state.devices.filter((device) => normalizeBase(device.url) !== url);
  saveDevices();
  delete state.deviceStatus[url];
  state.deviceSignature = '';
  if (state.base === url) {
    switchDevice(location.origin);
    return;
  }
  renderDevices();
}

function resetData() {
  stopLive();
  stopPolling();
  state.status = null;
  state.connected = false;
  state.live = false;
  state.events = [];
  // Energieplaene gehoeren zum alten Agenten.
  state.powerPlans = null;
  state.plansLoading = false;
  state.plansUnsupported = false;
  plansSignature = '';
  state.metrics = null;
  state.cpuHistory = [];
  state.ramHistory = [];
  state.plugin = null;
  state.games = [];
  state.selectedGame = '';
  state.gameSignature = '';
  state.timerSignature = '';
  state.pendingTotal = null;
  state.timerDraft = { h: 1, m: 0, s: 0 };
  state.pairing = null;
  state.role = 'admin';
  state.users = [];
  state.usersPrimary = null;
  state.routines = [];
  state.routineSignature = '';
  state.deviceSignature = '';
  // Tab-gebundene Daten gehören zum alten Agenten.
  state.sensors = null;
  state.sensorsAt = 0;
  state.sensorsError = '';
  state.sensorsSignature = '';
  state.sensorNulls = { cpu: 0, ram: 0, gpu: 0, net: 0 };
  state.warnings = null;
  state.warningsError = '';
  state.warningsSignature = '';
  // Plugins (Raster/Detail) und Spiel-Konfiguration gehören zum alten Agenten.
  state.pluginDetail = null;
  state.pluginTileSignature = '';
  state.pluginOutput = '';
  state.pluginOutputError = '';
  state.pluginSettings = null;
  state.pluginSettingsValues = {};
  state.pluginSettingsError = '';
  state.gameConfig = null;
  state.gameConfigError = '';
  state.gameDetailSignature = '';
  stopPluginDetailPolling();
  state.pluginDetailActionsSignature = '';
  // Routinen: Vorlagen erneut laden, Verlauf zuklappen.
  state.routineTemplates = [];
  state.routineTemplatesLoaded = false;
  state.expandedRoutine = '';
  condPluginSignature = null;
  templateButtonsSignature = '';
  statusSignature = '';
  eventsSignature = '';
  usersSignature = '';
  // Wake & Auto-Login (ADR-002): Registry-Status gehört zum alten Agenten.
  state.autoLogon = null;
  state.autoLogonError = '';
  state.autoLogonSignature = '';
  state.autoLogonHint = '';
  state.autoLogonHintError = false;
  state.autoLogonSetupMessage = '';
  state.autoLogonSetupError = false;
  state.autoLogonSetupBusy = false;
  const autoLogonPass = $('autoLogonPass');
  if (autoLogonPass) autoLogonPass.value = '';
  // Login-QR und Passwortfeld gehören zum alten Agenten.
  hidePhoneQr(true);
  hideSetupLoginQr();
  state.phoneLoginBusy = false;
  state.setupRequired = false;
  phoneLoginSignature = '';
  const phoneLoginUser = $('phoneLoginUser');
  if (phoneLoginUser) phoneLoginUser.value = '';
  // Log/Verlauf (Phase W2): Filter und Suche gehören zum alten Agenten.
  state.logFilter = 'all';
  state.logQuery = '';
  const searchBox = $('logSearch');
  if (searchBox) searchBox.value = '';
  syncLogFilterChips();
  $('fileLog').textContent = 'Wird geladen …';
}

function switchDevice(url) {
  const base = normalizeBase(url);
  if (!base || base === state.base) return;
  state.base = base;
  localStorage.setItem(ACTIVE_DEVICE_KEY, base);
  resetData();
  render();
  resume();
}

async function refreshIdentity() {
  if (!isOwnOrigin()) {
    state.pairing = null;
    return;
  }
  try {
    state.pairing = await api('/pairing-info');
  } catch (error) {
    state.pairing = null;
  }
}

async function resume() {
  await refreshIdentity();
  await tick();
  startLive();
  startSlow();
  startPolling();
  syncTabPolling();
}


/* ---------------- Routinen (Phase 4 + Phase E) ----------------
   Vertrag: GET /routines liefert `now`, `routines[]` mit `trigger`, `actions`,
   `last_run`, `history` (max. 5), `next_run` und `next_in`. Auslöser sind
   `time` (HH:MM + Wochentage), `manual` oder `event` (game_stopped /
   download_done / idle); Bedingungen stehen unter `trigger.conditions`. */

const DAY_LABELS = ['Mo', 'Di', 'Mi', 'Do', 'Fr', 'Sa', 'So'];
// Kurztexte der Ereignis-Auslöser (Spiegel von routines::EVENTS im Agenten).
const ROUTINE_EVENTS = {
  game_stopped: 'Spiel beendet',
  download_done: 'Download fertig (nicht mehr unterstützt)',
  idle: 'PC inaktiv',
};

/// "Mo–Fr 18:00", "Bei Download fertig", "Manuell".
function triggerText(routine) {
  const trigger = routine.trigger || {};
  if (trigger.type === 'event') {
    const label = ROUTINE_EVENTS[trigger.event] || trigger.event || 'Ereignis';
    const minutes = typeof trigger.idle_minutes === 'number' ? trigger.idle_minutes : 0;
    return 'Bei ' + label + (trigger.event === 'idle' && minutes ? ' (' + minutes + ' min)' : '');
  }
  if (trigger.type !== 'time') return 'Manuell';
  const days = Array.isArray(trigger.days) ? trigger.days : [];
  let dayText = 'Täglich';
  if (days.length && days.length < 7) {
    const workdays = days.length === 5 && days.every((day) => day <= 5);
    const weekend = days.length === 2 && days.indexOf(6) >= 0 && days.indexOf(7) >= 0;
    dayText = workdays ? 'Mo–Fr'
      : (weekend ? 'Sa–So' : days.map((day) => DAY_LABELS[day - 1]).join(', '));
  }
  return dayText + ' ' + (trigger.at || '--:--');
}

/// Kurztext der Bedingungen (leer = keine Einschränkung).
function conditionsText(routine) {
  const trigger = routine.trigger || {};
  const conditions = trigger.conditions || {};
  const parts = [];
  const days = Array.isArray(conditions.days) ? conditions.days : [];
  if (days.length) parts.push(days.map((day) => DAY_LABELS[day - 1]).join(', '));
  if (conditions.plugin) parts.push('PC-App ' + conditions.plugin);
  if (conditions.power_plan) {
    parts.push('Plan ' + (PLANS[conditions.power_plan] || conditions.power_plan));
  }
  return parts.join(' · ');
}

/// "Nächster Lauf: 2026-11-24 18:00 (in 20 h)" aus `next_run`/`next_in`.
function nextText(routine) {
  if (!routine.enabled) return 'aus';
  const trigger = routine.trigger || {};
  if (routine.next_run) {
    const soon = (typeof routine.next_in === 'number' && routine.next_in > 0)
      ? ' (in ' + fmtTime(routine.next_in) + ')' : '';
    return 'Nächster Lauf: ' + routine.next_run + soon;
  }
  return trigger.type === 'time' ? 'Nächster Lauf: –' : 'kein fester Termin';
}

function actionListText(routine) {
  const actions = Array.isArray(routine.actions) ? routine.actions : [];
  return actions.map((action) => {
    const wait = (typeof action.wait === 'number' && action.wait > 0)
      ? ' (nach ' + action.wait + ' s)' : '';
    if (action.type === 'shutdown') return 'Herunterfahren in ' + action.delay + ' s' + wait;
    if (action.type === 'hibernate') return 'Ruhezustand' + wait;
    if (action.type === 'power_plan') {
      return 'Energieplan ' + (PLANS[action.plan] || action.plan) + wait;
    }
    return String(action.type) + wait;
  }).join(' · ');
}

async function refreshRoutines() {
  if (!state.connected) {
    state.routines = [];
    return;
  }
  try {
    const data = await api('/routines');
    state.routines = Array.isArray(data.routines) ? data.routines : [];
  } catch (error) {
    // Kachel behält den letzten Stand (z. B. alter Agent ohne /routines).
  }
}

function renderRoutines() {
  const box = $('routineList');
  if (!box) return;
  // Nur im sichtbaren Routinen-Tab zeichnen (Aufrufer: render(), refreshRoutines-Handler).
  if (state.activeTab !== 'routines') return;
  $('routineForm').hidden = !canWrite();
  $('routineHint').textContent = canWrite()
    ? 'Höchstens 20 Routinen, drei Schritte je Routine. Herunterfahren beendet den PC – deshalb nur als letzter Schritt.'
    : 'Diese Sitzung hat nur Lesezugriff.';
  renderRoutinePluginOptions();
  renderRoutineTemplates();

  const list = state.routines || [];
  const signature = JSON.stringify(list) + '#' + canWrite() + '#' + state.expandedRoutine;
  if (signature === state.routineSignature) return;
  state.routineSignature = signature;

  if (!list.length) {
    box.innerHTML = '<div class="empty-state"><strong>Noch keine Routinen</strong>' +
      '<span>Lege unten eine Routine an oder starte mit einer Vorlage.</span></div>';
    return;
  }

  box.innerHTML = list.map((routine) => {
    const open = state.expandedRoutine === routine.id;
    const history = Array.isArray(routine.history) ? routine.history.slice(0, 5) : [];
    const conditions = conditionsText(routine);
    return '<div class="routine-card" data-id="' + esc(routine.id) + '">' +
      '<div class="routine-top">' +
        '<span class="dot ' + (routine.enabled ? 'ok' : '') + '" aria-hidden="true"></span>' +
        '<div class="grow">' +
          '<div class="routine-title">' + esc(routine.name) + '</div>' +
          '<div class="routine-meta">' +
            '<span class="chip">' + esc(triggerText(routine)) + '</span>' +
            '<span class="pill-soft">' + esc(nextText(routine)) + '</span>' +
            (conditions ? '<span class="pill-soft">nur ' + esc(conditions) + '</span>' : '') +
          '</div>' +
        '</div>' +
      '</div>' +
      '<p class="routine-desc">' + esc(actionListText(routine)) + '</p>' +
      '<div class="routine-actions">' +
        '<button type="button" class="ghost" data-act="history" aria-expanded="' + (open ? 'true' : 'false') +
        '">' + (open ? 'Verlauf ausblenden' : 'Verlauf anzeigen') + '</button>' +
        (canWrite()
          ? '<button type="button" data-act="toggle">' + (routine.enabled ? 'Ausschalten' : 'Einschalten') + '</button>' +
            '<button type="button" data-act="run">Jetzt ausführen</button>' +
            '<button type="button" class="stop" data-act="remove">Entfernen</button>'
          : '<span class="chip">' + (routine.enabled ? 'an' : 'aus') + '</span>') +
      '</div>' +
      (open
        ? '<div class="routine-history">' + (history.length
          ? history.map((entry) => esc(String(entry.at || '') + ' · ' + String(entry.text || '')))
            .join('<br>')
          : 'Noch kein Lauf.') + '</div>'
        : '') +
      '</div>';
  }).join('');

  box.querySelectorAll('.routine-card').forEach((row) => {
    const routine = list.find((entry) => entry.id === row.dataset.id);
    if (!routine) return;
    const history = row.querySelector('[data-act="history"]');
    if (history) history.onclick = () => toggleRoutineHistory(routine);
    const toggle = row.querySelector('[data-act="toggle"]');
    if (toggle) toggle.onclick = () => runAction(() => toggleRoutine(routine));
    const run = row.querySelector('[data-act="run"]');
    if (run) run.onclick = () => runAction(() => runRoutine(routine));
    const remove = row.querySelector('[data-act="remove"]');
    if (remove) remove.onclick = () => runAction(() => removeRoutine(routine));
  });
}

/// Klappt den Verlauf einer Routine auf oder zu (höchstens einer gleichzeitig).
function toggleRoutineHistory(routine) {
  state.expandedRoutine = state.expandedRoutine === routine.id ? '' : routine.id;
  state.routineSignature = '';
  renderRoutines();
}

/// Ergebnis eines Laufs/Anlegens unter der Liste anzeigen (kein Fehler-Banner).
function showRoutineResult(text) {
  const line = $('routineLastRun');
  if (line) line.textContent = text || '';
}

async function toggleRoutine(routine) {
  // Immer das ganze Objekt senden; `next_run`/`next_in` ignoriert der Agent.
  const body = Object.assign({}, routine, { enabled: !routine.enabled });
  await api('/routines', { method: 'POST', body: JSON.stringify(body) });
  await refreshRoutines();
}

async function runRoutine(routine) {
  const ok = await askConfirm({
    title: 'Routine ausführen',
    text: '„' + routine.name + '“ jetzt ausführen?\n' + actionListText(routine),
    ok: 'Ausführen',
    danger: true,
  });
  if (!ok) return;
  const answer = await api('/routines/' + encodeURIComponent(routine.id) + '/run',
    { method: 'POST' });
  // Antwort ist `{"ok":true,"detail":"..."}` (die Kette läuft danach weiter).
  showRoutineResult('„' + routine.name + '“ gestartet: ' +
    ((answer && answer.detail) || 'Aktionen laufen.'));
  await refreshRoutines();
}

async function removeRoutine(routine) {
  const ok = await askConfirm({
    title: 'Routine entfernen',
    text: '„' + routine.name + '“ wirklich entfernen?',
    ok: 'Entfernen',
    danger: true,
  });
  if (!ok) return;
  await api('/routines/' + encodeURIComponent(routine.id), { method: 'DELETE' });
  if (state.expandedRoutine === routine.id) state.expandedRoutine = '';
  await refreshRoutines();
  showRoutineResult('„' + routine.name + '“ entfernt.');
}

function selectedRoutineDays() {
  return Array.prototype.slice.call(document.querySelectorAll('#routineDays button.on'))
    .map((button) => Number(button.dataset.day));
}

function selectedConditionDays() {
  return Array.prototype.slice.call(document.querySelectorAll('#routineCondDays button.on'))
    .map((button) => Number(button.dataset.day));
}

/// Zeigt nur die Felder des gewählten Auslösers (Uhrzeit oder Ereignis).
function updateRoutineTriggerForm() {
  const select = $('routineTrigger');
  const kind = select ? select.value : 'time';
  const timeBox = $('routineTimeBox');
  const eventBox = $('routineEventBox');
  if (timeBox) timeBox.hidden = kind !== 'time';
  if (eventBox) eventBox.hidden = kind !== 'event';
  const idle = $('routineIdle');
  if (idle) idle.hidden = ($('routineEvent') && $('routineEvent').value !== 'idle');
}

/* ---- Schritte des Formulars (Phase E3: 1-3 Aktionen mit Wartezeit) ---- */

const ROUTINE_STEP_LABELS = {
  hibernate: 'Ruhezustand',
  power_plan: 'Energieplan',
  shutdown: 'Herunterfahren',
};

/// Baut die Schritt-Zeilen; die Werte stehen als Rohtext im Zustand, damit ein
/// Neuzeichnen (z. B. nach einem Wechsel der Aktion) nichts verliert.
function renderRoutineSteps() {
  const box = $('routineSteps');
  if (!box) return;
  const steps = state.routineSteps || [];
  const write = canWrite();
  if (!steps.length) {
    box.innerHTML = '<div class="mut">Kein Schritt – bitte „Schritt hinzufügen“ nutzen.</div>';
    return;
  }
  box.innerHTML = steps.map((step, index) => {
    const number = index + 1;
    const options = Object.keys(ROUTINE_STEP_LABELS).map((value) =>
      '<option value="' + value + '"' + (step.type === value ? ' selected' : '') + '>' +
      ROUTINE_STEP_LABELS[value] + '</option>').join('');
    const plans = Object.keys(PLANS).map((key) =>
      '<option value="' + key + '"' + (step.plan === key ? ' selected' : '') + '>' +
      PLANS[key] + '</option>').join('');
    return '<div class="step-card" data-step-row="' + index + '">' +
      '<div class="step-head"><span class="step-badge">' + number + '</span>' +
      '<div class="grow"><strong>' + esc(ROUTINE_STEP_LABELS[step.type] || step.type) + '</strong>' +
      '<div class="sub">Wartezeit davor ' + esc(String(step.wait || '0')) + ' s' +
      (step.type === 'shutdown' ? ' · Countdown ' + esc(String(step.delay || '0')) + ' s' : '') +
      '</div></div>' +
      (write && steps.length > 1
        ? '<button type="button" class="ghost small-btn" data-step-remove="' + index + '">Entfernen</button>' : '') +
      '</div>' +
      '<div class="form-grid three">' +
      '<label>Aktion<select data-step="' + index + '" data-field="type" aria-label="Aktion für Schritt ' +
      number + '"' + (write ? '' : ' disabled') + '>' + options + '</select></label>' +
      '<label>Wartezeit (s)<input data-step="' + index + '" data-field="wait" type="number" min="0" max="' +
      ROUTINE_WAIT_MAX + '" step="1" value="' + esc(String(step.wait || '0')) +
      '" aria-label="Wartezeit vor Schritt ' + number + ' in Sekunden"' +
      (write ? '' : ' disabled') + '></label>' +
      (step.type === 'shutdown'
        ? '<label>Countdown (s)<input data-step="' + index + '" data-field="delay" type="number" min="0" max="86400" ' +
          'step="10" value="' + esc(String(step.delay || '60')) +
          '" aria-label="Countdown von Schritt ' + number + ' in Sekunden"' +
          (write ? '' : ' disabled') + '></label>'
        : '') +
      (step.type === 'power_plan'
        ? '<label>Energieplan<select data-step="' + index + '" data-field="plan" aria-label="Energieplan für Schritt ' +
          number + '"' + (write ? '' : ' disabled') + '>' + plans + '</select></label>'
        : '') +
      '</div>' +
      '<div class="sub">Reihenfolge: Aktion · Wartezeit davor (0–' + ROUTINE_WAIT_MAX +
      ' s) · Countdown · Energieplan. Herunterfahren nur als letzter Schritt.</div>' +
      '</div>';
  }).join('');
}

/// Eingaben der Schritte übernehmen; ein Wechsel der Aktion zeichnet neu.
function onRoutineStepInput(event) {
  const element = event.target.closest('[data-field]');
  if (!element) return;
  const index = Number(element.dataset.step);
  const step = state.routineSteps[index];
  if (!step) return;
  const field = element.dataset.field;
  step[field] = element.value;
  if (field !== 'type') return;

  // Herunterfahren beendet den PC: hoechstens einmal und nur am Ende.
  if (step.type === 'shutdown') {
    state.routineSteps.forEach((other, otherIndex) => {
      if (otherIndex !== index && other.type === 'shutdown') other.type = 'hibernate';
    });
    if (index !== state.routineSteps.length - 1) {
      state.routineSteps.splice(index, 1);
      state.routineSteps.push(step);
    }
  }
  renderRoutineSteps();
}

/// Rohtext aus einem Zahlenfeld pruefen; `null` = ungueltig.
function stepNumber(raw, min, max, fallback) {
  const text = String(raw === undefined || raw === null ? '' : raw).trim().replace(',', '.');
  if (!text) return fallback;
  const value = Number(text);
  if (!isFinite(value) || value < min || value > max) return null;
  return Math.round(value);
}

/// Baut `actions` aus den Formular-Schritten (mit Pruefung im UI).
function routineActionsFromSteps() {
  const steps = state.routineSteps || [];
  if (!steps.length) {
    showBanner('Bitte mindestens einen Schritt anlegen.', 'warn');
    return null;
  }
  if (steps.length > ROUTINE_MAX_STEPS) {
    showBanner('Höchstens ' + ROUTINE_MAX_STEPS + ' Schritte je Routine.', 'warn');
    return null;
  }
  const actions = [];
  for (let i = 0; i < steps.length; i++) {
    const step = steps[i];
    const wait = stepNumber(step.wait, 0, ROUTINE_WAIT_MAX, 0);
    if (wait === null) {
      showBanner('Wartezeit vor Schritt ' + (i + 1) + ' muss zwischen 0 und ' +
        ROUTINE_WAIT_MAX + ' Sekunden liegen.', 'warn');
      return null;
    }
    if (step.type === 'shutdown') {
      if (i + 1 !== steps.length) {
        showBanner('Herunterfahren muss der letzte Schritt sein.', 'warn');
        return null;
      }
      const delay = stepNumber(step.delay, 0, 86400, 60);
      if (delay === null) {
        showBanner('Der Countdown von Schritt ' + (i + 1) +
          ' muss zwischen 0 und 86400 Sekunden liegen.', 'warn');
        return null;
      }
      actions.push({ type: 'shutdown', delay, wait });
    } else if (step.type === 'hibernate') {
      actions.push({ type: 'hibernate', wait });
    } else if (step.type === 'power_plan') {
      actions.push({ type: 'power_plan', plan: step.plan || 'high', wait });
    } else {
      showBanner('Unbekannter Schritt ' + (i + 1) + '.', 'warn');
      return null;
    }
  }
  return actions;
}

/* ---- Bedingungen: Plugin-Auswahl aus GET /plugins ---- */

let condPluginSignature = null;

function renderRoutinePluginOptions() {
  const select = $('routineCondPlugin');
  if (!select) return;
  const plugins = state.plugins || [];
  const signature = plugins.map((item) => item.id).join(',');
  if (signature === condPluginSignature) return;
  condPluginSignature = signature;
  const current = select.value;
  select.innerHTML = '<option value="">PC-App: egal</option>' + plugins.map((item) =>
    '<option value="' + esc(item.id) + '">' + esc(item.name || item.id) + '</option>').join('');
  select.value = plugins.some((item) => item.id === current) ? current : '';
}

/* ---- Vorlagen (Phase E5, GET /routine-templates) ---- */

/// Vorlagen einmal je Geraet laden; 404 = alter Agent, Abschnitt bleibt aus.
async function loadRoutineTemplates() {
  if (state.routineTemplatesLoaded || !state.connected) return;
  try {
    const data = await api('/routine-templates');
    state.routineTemplates = Array.isArray(data && data.templates) ? data.templates : [];
    state.routineTemplatesLoaded = true;
  } catch (error) {
    state.routineTemplates = [];
    // 404 heisst „kennt der Agent nicht“ – kein zweiter Versuch, kein Fehler.
    state.routineTemplatesLoaded = !!(error && error.status === 404);
  }
  renderRoutineTemplates();
}

let templateButtonsSignature = '';

function renderRoutineTemplates() {
  const box = $('routineTemplates');
  const host = $('routineTemplateBtns');
  if (!box || !host) return;
  const templates = state.routineTemplates || [];
  if (!templates.length) {
    box.hidden = true;
    host.innerHTML = '';
    templateButtonsSignature = '';
    return;
  }
  box.hidden = false;
  const signature = templates.map((template) => template.id).join(',') + '#' + canWrite();
  if (signature === templateButtonsSignature) return;
  templateButtonsSignature = signature;
  const write = canWrite();
  host.innerHTML = templates.map((template) =>
    '<button type="button" class="ghost" data-template="' + esc(template.id) + '"' +
    (write ? '' : ' disabled') + '>' + esc(template.name || template.id) + '</button>').join('');
}

/// Frische Routine aus einer Vorlage: freie ID, kein Verlauf, eingeschaltet.
function routineFromTemplate(template) {
  const used = (state.routines || []).map((entry) => entry.id);
  const base = String(template.id || 'routine').replace(/[^a-z0-9_-]/gi, '-') || 'routine';
  let id = base;
  if (used.indexOf(id) >= 0) {
    id = '';
    for (let i = 2; i < 100; i++) {
      if (used.indexOf(base + '-' + i) < 0) { id = base + '-' + i; break; }
    }
    if (!id) id = base + '-' + Date.now().toString(36);
  }
  const trigger = Object.assign({
    type: 'manual', at: '', days: [], event: '', idle_minutes: 30,
    conditions: { days: [], plugin: '', power_plan: '' },
  }, template.trigger || {});
  const actions = Array.isArray(template.actions)
    ? template.actions.map((action) => Object.assign(
      { type: 'hibernate', delay: 60, plan: '', wait: 0 }, action))
    : [];
  return { id, name: template.name || base, enabled: true, trigger, actions };
}

async function createRoutineFromTemplate(templateId) {
  if (!guardWrite()) return;
  const template = (state.routineTemplates || []).find((entry) => entry.id === templateId);
  if (!template) return;
  const body = routineFromTemplate(template);
  const ok = await askConfirm({
    title: 'Vorlage anlegen',
    text: 'Routine „' + body.name + '“ aus der Vorlage anlegen?\n' +
      triggerText(body) + '\n' + actionListText(body),
    ok: 'Anlegen',
  });
  if (!ok) return;
  try {
    await api('/routines', { method: 'POST', body: JSON.stringify(body) });
    clearBanner();
    showRoutineResult('Vorlage „' + body.name + '“ als „' + body.id + '“ angelegt.');
    await refreshRoutines();
  } catch (error) {
    showBanner('Vorlage konnte nicht angelegt werden: ' + error.message, 'warn');
  }
  render();
}

/* ---- Neue Routine aus dem Formular (POST /routines mit dem ganzen Objekt) ---- */

async function addRoutine() {
  if (!guardWrite()) return;
  const name = $('routineName').value.trim();
  if (!name) {
    showBanner('Bitte einen Namen für die Routine angeben.', 'warn');
    return;
  }

  const kind = $('routineTrigger').value;
  const trigger = {
    type: kind === 'event' ? 'event' : (kind === 'manual' ? 'manual' : 'time'),
    at: '',
    days: [],
    event: '',
    idle_minutes: 30,
    conditions: {
      days: selectedConditionDays(),
      plugin: $('routineCondPlugin').value,
      power_plan: $('routineCondPlan').value,
    },
  };
  if (trigger.type === 'time') {
    const at = $('routineTime').value;
    if (!/^\d{2}:\d{2}$/.test(at)) {
      showBanner('Bitte eine Uhrzeit wählen (HH:MM).', 'warn');
      return;
    }
    trigger.at = at;
    trigger.days = selectedRoutineDays();
  } else if (trigger.type === 'event') {
    const event = $('routineEvent').value;
    trigger.event = ROUTINE_EVENTS[event] ? event : 'game_stopped';
    if (trigger.event === 'idle') {
      const minutes = stepNumber($('routineIdle').value, 1, 1440, 30);
      if (minutes === null) {
        showBanner('Die Idle-Zeit muss zwischen 1 und 1440 Minuten liegen.', 'warn');
        return;
      }
      trigger.idle_minutes = minutes;
    }
  }

  const actions = routineActionsFromSteps();
  if (!actions) return;

  const body = { name, enabled: true, trigger, actions };
  $('btnAddRoutine').disabled = true;
  try {
    const answer = await api('/routines', { method: 'POST', body: JSON.stringify(body) });
    clearBanner();
    const created = (answer && answer.routine) ? answer.routine : body;
    // Formular zurücksetzen: Name, Tage, Bedingungen und Schritte.
    $('routineName').value = '';
    document.querySelectorAll('#routineDays button.on, #routineCondDays button.on')
      .forEach((button) => {
        button.classList.remove('on');
        button.setAttribute('aria-pressed', 'false');
      });
    $('routineCondPlugin').value = '';
    $('routineCondPlan').value = '';
    state.routineSteps = [{ type: 'hibernate', delay: '60', plan: 'high', wait: '0' }];
    renderRoutineSteps();
    await refreshRoutines();
    const stored = (state.routines || []).find((entry) => entry.id === created.id) || created;
    showRoutineResult('Routine „' + name + '“ angelegt · ' + triggerText(stored) +
      ' · ' + nextText(stored));
  } catch (error) {
    showBanner('Routine konnte nicht gespeichert werden: ' + error.message, 'warn');
  } finally {
    $('btnAddRoutine').disabled = false;
    render();
  }
}

/* ---------------- Benutzer & Rechte ---------------- */

let usersSignature = '';

async function refreshUsers() {
  if (!state.connected || !canWrite()) {
    state.users = [];
    state.usersPrimary = null;
    return;
  }
  try {
    const data = await api('/users');
    state.users = data.users || [];
    state.usersPrimary = data.primary || null;
    if (Array.isArray(data.cors_origins)) state.corsOrigins = data.cors_origins;
  } catch (error) {
    // Kein Admin / alter Agent: Kachel bleibt bei dem, was sie hat.
  }
}

function renderUsers() {
  const box = $('userList');
  if (!box) return;
  const form = $('userForm');
  form.hidden = !canWrite();

  const list = [];
  if (state.usersPrimary) {
    list.push({ user: state.usersPrimary.user, role: state.usersPrimary.role, primary: true });
  }
  state.users.forEach((entry) => list.push({ user: entry.user, role: entry.role, primary: false }));

  const signature = JSON.stringify(list) + '#' + canWrite();
  if (signature !== usersSignature) {
    usersSignature = signature;
    box.innerHTML = list.length
      ? list.map((entry) =>
        '<div class="devrow">' +
        '<div class="grow">' + esc(entry.user) +
        (entry.primary ? ' <span class="sub">(Hauptbenutzer)</span>' : '') + '</div>' +
        '<span class="chip">' + esc(entry.role) + '</span>' +
        (!entry.primary && canWrite()
          ? '<button type="button" data-user="' + esc(entry.user) + '">Entfernen</button>'
          : '') +
        '</div>'
      ).join('')
      : '<div class="mut">Noch keine Zugangsdaten eingerichtet.</div>';

    box.querySelectorAll('button[data-user]').forEach((button) => {
      button.onclick = () => removeUser(button.dataset.user);
    });
  }

  $('usersHint').textContent = canWrite()
    ? 'Neue Benutzer gelten sofort, ohne Neustart.'
    : 'Diese Sitzung hat nur Lesezugriff.';
}

async function addUser() {
  if (!guardWrite()) return;
  const user = $('newUserName').value.trim();
  const password = $('newUserPass').value;
  const role = $('newUserRole').value;
  if (!user) {
    showBanner('Bitte einen Benutzernamen angeben.', 'warn');
    return;
  }
  if (password.length < 8) {
    showBanner('Das Passwort braucht mindestens 8 Zeichen.', 'warn');
    return;
  }
  $('btnAddUser').disabled = true;
  try {
    await api('/users', { method: 'POST', body: JSON.stringify({ user, password, role }) });
    $('newUserName').value = '';
    $('newUserPass').value = '';
    clearBanner();
    await refreshUsers();
  } catch (error) {
    showBanner('Benutzer konnte nicht angelegt werden: ' + error.message, 'warn');
  } finally {
    $('btnAddUser').disabled = false;
    render();
  }
}

async function removeUser(user) {
  if (!guardWrite()) return;
  const ok = await askConfirm({
    title: 'Benutzer entfernen',
    text: 'Benutzer „' + user + '“ entfernen?',
    ok: 'Entfernen',
    danger: true,
  });
  if (!ok) return;
  try {
    await api('/users/' + encodeURIComponent(user), { method: 'DELETE' });
    clearBanner();
    await refreshUsers();
  } catch (error) {
    showBanner('Benutzer konnte nicht entfernt werden: ' + error.message, 'warn');
  }
  render();
}

/* ---------------- Start ---------------- */

async function boot() {
  applyTheme();
  mount();
  loadDevices();
  state.base = storedBase();

  // Ersteinrichtung nur am eigenen PC (fremde Agenten sind schon eingerichtet).
  if (isOwnOrigin()) {
    try {
      const setup = await api('/setup-status');
      if (setup && setup.required) {
        $('setup').hidden = false;
        showSetup(1);
        return;
      }
    } catch (error) {
      // Agent nicht erreichbar: Dashboard zeigen, Banner erklärt es
    }
  }

  // Tab-Switching (selectTab startet/stoppt auch die Tab-Abfragen)
  document.querySelectorAll('.tab').forEach((btn) => {
    $('mobileTab').add(new Option(btn.textContent, btn.dataset.tab));
    btn.addEventListener('click', () => selectTab(btn.dataset.tab));
  });
  $('mobileTab').onchange = event => selectTab(event.target.value);
  // Pfeiltasten sowie Pos1/Ende wechseln den Tab (Tastaturbedienung der Leiste).
  const tabList = document.querySelector('.tabs');
  if (tabList) {
    tabList.addEventListener('keydown', (event) => {
      const tabs = Array.prototype.slice.call(tabList.querySelectorAll('.tab'));
      const active = event.target.closest ? event.target.closest('.tab') : null;
      const current = tabs.indexOf(active);
      if (current < 0) return;
      let next = -1;
      if (event.key === 'ArrowRight' || event.key === 'ArrowDown') next = (current + 1) % tabs.length;
      else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') next = (current - 1 + tabs.length) % tabs.length;
      else if (event.key === 'Home') next = 0;
      else if (event.key === 'End') next = tabs.length - 1;
      if (next < 0) return;
      event.preventDefault();
      tabs[next].focus();
      selectTab(tabs[next].dataset.tab);
    });
  }
  // Gespeicherten Tab wiederherstellen (nur bekannte Tabs übernehmen)
  const knownTabs = Array.prototype.map.call(document.querySelectorAll('.tab'),
    (el) => el.dataset.tab);
  let savedTab = 'overview';
  try { savedTab = localStorage.getItem('pcTab') || 'overview'; } catch (e) { /* egal */ }
  const savedBtn = knownTabs.indexOf(savedTab) >= 0
    ? document.querySelector('.tab[data-tab="' + savedTab + '"]')
    : null;
  if (savedBtn) savedBtn.click();

  $('app').hidden = false;
  // Beim Wiederherstellen des gespeicherten Tabs (z. B. „Einstellungen“ am Handy)
  // sichtbar der aktive Reiter statt des linken Anfangs der Tab-Leiste.
  const activeTabButton = document.querySelector('.tab.on');
  if (activeTabButton && activeTabButton.scrollIntoView) {
    activeTabButton.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }
  await refreshIdentity();
  await tick();
  await refreshPlugin();
  await refreshRoutines();
  // Vorlagen und die Plugin-Auswahl der Routinen-Bedingungen einmal vorladen.
  await loadRoutineTemplates();
  renderRoutinePluginOptions();
  render();
  startLive();
  startSlow();
  startPolling();
  // Tab-Abfragen erst jetzt – vorher ist die Verbindung noch unbekannt.
  syncTabPolling();
}

document.addEventListener('DOMContentLoaded', boot);
