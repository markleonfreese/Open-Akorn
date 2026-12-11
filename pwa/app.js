const statusText = document.querySelector('#statusText');
const detailText = document.querySelector('#detailText');
const stateDot = document.querySelector('#stateDot');
const ageText = document.querySelector('#ageText');
const demoBanner = document.querySelector('#demoBanner');
const openLidSimulationSection = document.querySelector('#openLidSimulation');
const openLidSimulationStatus = document.querySelector('#openLidSimulationStatus');
const openLidRunSimulationButton = document.querySelector('#openLidRunSimulation');
const openLidUnknownAckButton = document.querySelector('#openLidUnknownAckSimulation');
const openLidResetSimulationButton = document.querySelector('#openLidResetSimulation');
const openLidSimulation = window.OpenAkornOpenLidMode.createSimulation();
const installButton = document.querySelector('#installButton');
const displayUnitPreference = document.querySelector('#displayUnitPreference');
const copyDiagnosticsButton = document.querySelector('#copyDiagnostics');
const diagnosticsStatus = document.querySelector('#diagnosticsStatus');
const chamberAlertForm = document.querySelector('#chamberAlertForm');
const chamberAlertStatus = document.querySelector('#chamberAlertStatus');
const chamberAlertEnabledInput = document.querySelector('#chamberAlertEnabled');
const chamberAlertTracker = window.OpenAkornChamberDriftAlerts.createTracker();
const cookTimerForm = document.querySelector('#cookTimerForm');
const cookTimerMinutes = document.querySelector('#cookTimerMinutes');
const cookTimerStatus = document.querySelector('#cookTimerStatus');
const cancelCookTimer = document.querySelector('#cancelCookTimer');
const enableTimerNotifications = document.querySelector('#enableTimerNotifications');
const enableProbeTargetAlerts = document.querySelector('#enableProbeTargetAlerts');
const probeTargetAlertsNote = document.querySelector('#probeTargetAlertsNote');
const enablePitTargetAlert = document.querySelector('#enablePitTargetAlert');
const pitTargetAlertNote = document.querySelector('#pitTargetAlertNote');
const temperatureChart = document.querySelector('#temperatureChart');
const temperatureGraphNote = document.querySelector('#temperatureGraphNote');
const sessionList = document.querySelector('#sessionList');
const clearSessionHistory = document.querySelector('#clearSessionHistory');
const exportSessionHistory = document.querySelector('#exportSessionHistory');
const showLiveGraph = document.querySelector('#showLiveGraph');
const sessionStorageNote = document.querySelector('#sessionStorageNote');
const grillProfilesSection = document.querySelector('#grillProfiles');
const savedGrillProfile = document.querySelector('#savedGrillProfile');
const grillProfileName = document.querySelector('#grillProfileName');
const grillProfileTransport = document.querySelector('#grillProfileTransport');
const grillProfileEndpoint = document.querySelector('#grillProfileEndpoint');
const bleScanner = document.querySelector('#bleScanner');
const scanBleGrills = document.querySelector('#scanBleGrills');
const bleScanStatus = document.querySelector('#bleScanStatus');
const bleScanResults = document.querySelector('#bleScanResults');
const saveGrillProfile = document.querySelector('#saveGrillProfile');
const connectGrillProfile = document.querySelector('#connectGrillProfile');
const forgetGrillProfile = document.querySelector('#forgetGrillProfile');
const grillProfileStatus = document.querySelector('#grillProfileStatus');
let sessionStorage = null;
try { sessionStorage = window.localStorage; } catch (_error) {}
const cookSessions = window.OpenAkornSessionHistory.createSessionHistory(sessionStorage);
const grillProfileStore = window.OpenAkornGrillProfiles.createProfileStore(sessionStorage);
let installPrompt = null;
let cookTimerDeadline = null;
let cookTimerFinishedAnnounced = false;
let timerNotificationsEnabled = typeof Notification !== 'undefined' && Notification.permission === 'granted';
let probeTargetAlertsEnabled = false;
let probeTargetAlertTracker = window.OpenAkornProbeTargetAlerts.createProbeTargetAlertTracker();
let pitTargetAlertsEnabled = false;
let pitTargetAlertTracker = window.OpenAkornProbeTargetAlerts.createPitTargetAlertTracker();
let temperatureSamples = [];
let graphSource = null;
let lastConnectionGeneration = null;
let lastGraphSampleAt = 0;
let selectedSessionId = null;
let latestStatusPayload = null;
let openLidSimulationTimer = null;
let openLidSimulationRunning = false;
let openLidSimulationContext = null;
let openLidSimulationTemperatures = [];
let openLidSimulationIndex = 0;
let openLidSimulationAcknowledged = true;
let bleScanInProgress = false;
let preferredDisplayUnit = 'celsius';
let chamberAlertConfig = { ...window.OpenAkornChamberDriftAlerts.DEFAULTS, enabled: false };
let lastChamberSampleSequence = null;
try {
  const saved = JSON.parse(localStorage?.getItem('open-akorn-chamber-alerts-v1') || 'null');
  if (window.OpenAkornChamberDriftAlerts.validConfig(saved)) chamberAlertConfig = {
    ...saved,
    enabled: saved.enabled === true && window.OpenAkornChamberDriftAlerts.LIVE_ALERTS_PROTOCOL_VALIDATED,
  };
} catch (_error) {}
try {
  if (['celsius', 'fahrenheit'].includes(localStorage?.getItem(`open-akorn-display-unit-v1:${location.origin}`))) {
    preferredDisplayUnit = localStorage.getItem(`open-akorn-display-unit-v1:${location.origin}`);
  }
} catch (_error) {}
try {
  pitTargetAlertsEnabled = localStorage?.getItem('open-akorn-pit-target-alerts-v1') === 'true';
} catch (_error) {}

function temperature(value) {
  return typeof value === 'number' && Number.isFinite(value) ? value.toFixed(1) : '—';
}

function displayUnitSuffix() { return preferredDisplayUnit === 'fahrenheit' ? '°F' : '°C'; }

function displayTemperature(valueC, valueNative = null, nativeUnit = null) {
  return window.OpenAkornTemperatureDisplay.format(
    valueC, valueNative, nativeUnit, preferredDisplayUnit,
  );
}

function displayTemperatureWithUnit(valueC, valueF = null, nativeUnit = null) {
  return `${displayTemperature(valueC, valueF, nativeUnit)} ${displayUnitSuffix()}`;
}

function sanitisedDiagnostics(payload) {
  const states = ['waiting', 'connecting', 'live', 'stale', 'disconnected', 'unavailable'];
  const sources = ['tcp', 'ble', 'demo', 'none'];
  const nativeUnits = ['celsius', 'fahrenheit'];
  const errors = ['ambiguous-status-profile', 'invalid-status-frame', 'truncated-status-frame', 'tcp-unavailable', 'tcp-stream-closed', 'ble-unavailable', 'ble-status-stale', 'unknown-transport-error'];
  const rejectedFrameCodes = ['ambiguous-status-profile', 'invalid-status-frame', 'truncated-status-frame'];
  const count = (value) => Number.isSafeInteger(value) && value >= 0 ? value : 'unknown';
  const lastSeen = typeof payload?.last_seen_at === 'string' && Number.isFinite(Date.parse(payload.last_seen_at))
    ? new Date(payload.last_seen_at).toISOString()
    : 'unknown';
  return [
    'Open-Akorn connection diagnostics',
    'Schema: 2',
    `Connection: ${sources.includes(payload?.source) ? payload.source : 'unknown'}`,
    'Profile: local gateway only; endpoint redacted',
    `Status: ${states.includes(payload?.state) ? payload.state : 'unknown'}`,
    `Reading age: ${Number.isFinite(payload?.age_seconds) ? `${payload.age_seconds.toFixed(1)} s` : 'unknown'}`,
    `Last seen: ${lastSeen}`,
    `Controller unit: ${nativeUnits.includes(payload?.reading?.native_unit) ? payload.reading.native_unit : 'unknown'}`,
    `Valid frames: ${count(payload?.valid_frame_count)}`,
    `Rejected frames: ${count(payload?.rejected_frame_count)}`,
    `Last rejected frame: ${rejectedFrameCodes.includes(payload?.last_rejected_frame_code) ? payload.last_rejected_frame_code : 'none or unknown'}`,
    `Reconnects: ${count(payload?.reconnect_count)}`,
    `Last error: ${errors.includes(payload?.last_error_code) ? payload.last_error_code : 'none or unknown'}`,
    `Protocol profile: ${payload?.protocol_profile === 'apk-2.0.8-20-byte-status' ? payload.protocol_profile : 'unknown'}`,
    `Evidence: ${payload?.protocol_validation === 'static-only' ? 'static only; physical validation pending' : 'unknown'}`,
    'APK-derived status bytes 14–15 and fan setting bytes 16–17; timer bytes 4–5; alarm remains unknown',
    `Fixture: ${payload?.demo === true ? 'synthetic; no physical reading' : 'real transport candidate; hardware not verified'}`,
    `Mode: ${payload?.demo === true ? 'simulation' : 'read-only monitor'}`,
    'Transport: local TCP/BLE status only; writes disabled',
    'Sanitisation: grill addresses and Bluetooth names are excluded',
  ].join('\n');
}

function setTextIfChanged(element, value) {
  if (element.textContent !== value) element.textContent = value;
}

function renderTimerNotificationControl() {
  if (!enableTimerNotifications) return;
  const supported = typeof Notification !== 'undefined' && window.isSecureContext && 'serviceWorker' in navigator;
  enableTimerNotifications.hidden = !supported;
  if (!supported) return;
  const permission = Notification.permission;
  enableTimerNotifications.disabled = permission === 'denied' || timerNotificationsEnabled;
  enableTimerNotifications.textContent = timerNotificationsEnabled
    ? 'Timer alerts enabled'
    : permission === 'denied' ? 'Notifications blocked in browser settings' : 'Enable timer alerts';
}

function notifyCookTimerFinished() {
  if (!timerNotificationsEnabled || typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
  navigator.serviceWorker.ready
    .then((registration) => registration.showNotification('Cook timer finished', {
      body: 'Your local cook timer has finished. This does not indicate that food is safe.',
      icon: '/icon-192.png',
      tag: 'open-akorn-cook-timer',
    }))
    .catch(() => {});
}

function renderProbeTargetAlertControl() {
  if (!enableProbeTargetAlerts) return;
  const supported = typeof Notification !== 'undefined' && window.isSecureContext && 'serviceWorker' in navigator;
  enableProbeTargetAlerts.hidden = !supported;
  if (!supported) return;
  enableProbeTargetAlerts.disabled = Notification.permission === 'denied';
  enableProbeTargetAlerts.textContent = probeTargetAlertsEnabled
    ? 'Disable probe target alerts'
    : Notification.permission === 'denied' ? 'Notifications blocked in browser settings' : 'Enable probe target alerts';
  probeTargetAlertsNote.textContent = probeTargetAlertsEnabled
    ? 'Enabled on this device. Alerts need fresh connected readings while this page stays active; target values come from the controller. Not a food-safety alert.'
    : 'Optional local notification when a fresh connected probe reading crosses its controller-reported target. The page must stay active and connected. Not a food-safety alert.';
}

function notifyProbeTargetReached(event) {
  if (!probeTargetAlertsEnabled || typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
  navigator.serviceWorker.ready
    .then((registration) => registration.showNotification(`Probe ${event.probeNumber} reached target`, {
      body: `Reported target ${displayTemperatureWithUnit(event.targetC, event.targetF, event.nativeUnit)} reached. Check the food with a separate thermometer; this is not a food-safety alert.`,
      icon: '/icon-192.png',
      tag: `open-akorn-probe-target-${event.probeNumber}`,
    }))
    .catch(() => {});
}

function updateProbeTargetAlerts(payload) {
  const freshRealReading = window.OpenAkornSessionHistory.isFreshRealReading(payload) &&
    document.visibilityState === 'visible';
  if (!freshRealReading || !probeTargetAlertsEnabled) {
    probeTargetAlertTracker.breakContinuity();
    return;
  }
  probeTargetAlertTracker.update(payload.reading).forEach(notifyProbeTargetReached);
}

function renderPitTargetAlertControl() {
  if (!enablePitTargetAlert) return;
  const supported = typeof Notification !== 'undefined' && window.isSecureContext && 'serviceWorker' in navigator;
  enablePitTargetAlert.hidden = !supported;
  if (!supported) return;
  enablePitTargetAlert.disabled = Notification.permission === 'denied';
  enablePitTargetAlert.textContent = pitTargetAlertsEnabled
    ? 'Disable grill target alert'
    : Notification.permission === 'denied' ? 'Notifications blocked in browser settings' : 'Enable grill target alert';
  pitTargetAlertNote.textContent = pitTargetAlertsEnabled
    ? 'Enabled on this device. It needs fresh connected readings while this page stays active. This notice does not change the grill target and is not a safety alarm.'
    : 'Optional local notice when a fresh connected pit reading crosses the controller-reported grill target. The page must stay active and connected. Does not change the target.';
}

function notifyPitTargetReached(event) {
  if (!pitTargetAlertsEnabled || typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
  navigator.serviceWorker.ready
    .then((registration) => registration.showNotification('Grill target reached', {
      body: `Reported target ${displayTemperatureWithUnit(event.targetC, event.targetF, event.nativeUnit)} reached. Convenience notice only; not a safety alarm.`,
      icon: '/icon-192.png',
      tag: 'open-akorn-pit-target',
    }))
    .catch(() => {});
}

function updatePitTargetAlerts(payload) {
  const freshRealReading = window.OpenAkornSessionHistory.isFreshRealReading(payload) &&
    document.visibilityState === 'visible';
  if (!freshRealReading || !pitTargetAlertsEnabled || typeof Notification === 'undefined' || Notification.permission !== 'granted') {
    pitTargetAlertTracker.breakContinuity();
    return;
  }
  pitTargetAlertTracker.update(payload.reading).forEach(notifyPitTargetReached);
}

function notifyChamberDrift(event) {
  if (typeof Notification === 'undefined' || Notification.permission !== 'granted') return;
  navigator.serviceWorker.ready.then((registration) => registration.showNotification(
    event.direction === 'high' ? 'Chamber above your range' : 'Chamber below your range',
    {
      body: `The fresh chamber reading remained beyond ${event.thresholdC.toFixed(1)} °C for ${chamberAlertConfig.dwellSeconds} seconds. This is a convenience notice, not a safety alarm.`,
      icon: '/icon-192.png',
      tag: `open-akorn-chamber-${event.direction}`,
    },
  )).catch(() => {});
}

function updateChamberDriftAlerts(payload) {
  const live = window.OpenAkornChamberDriftAlerts.LIVE_ALERTS_PROTOCOL_VALIDATED &&
    chamberAlertConfig.enabled && window.OpenAkornSessionHistory.isFreshRealReading(payload) &&
    document.visibilityState === 'visible';
  const sampleAt = Number.isSafeInteger(payload?.sample_sequence) ? Date.now() : NaN;
  const currentC = payload?.reading?.pit?.current_c;
  if (!live || typeof Notification === 'undefined' || Notification.permission !== 'granted') {
    lastChamberSampleSequence = null;
    chamberAlertTracker.breakContinuity();
    return;
  }
  if (payload.sample_sequence === lastChamberSampleSequence) return;
  lastChamberSampleSequence = payload.sample_sequence;
  chamberAlertTracker.update({ currentC, sampleAt, now: Date.now(), config: chamberAlertConfig, live: true })
    .forEach(notifyChamberDrift);
}

function renderChamberAlertConfig() {
  document.querySelector('#chamberHighC').value = String(chamberAlertConfig.highC);
  document.querySelector('#chamberLowC').value = String(chamberAlertConfig.lowC);
  document.querySelector('#chamberDwellSeconds').value = String(chamberAlertConfig.dwellSeconds);
  document.querySelector('#chamberHysteresisC').value = String(chamberAlertConfig.hysteresisC);
  chamberAlertEnabledInput.checked = chamberAlertConfig.enabled;
  chamberAlertEnabledInput.disabled = !window.OpenAkornChamberDriftAlerts.LIVE_ALERTS_PROTOCOL_VALIDATED;
  chamberAlertStatus.textContent = !window.OpenAkornChamberDriftAlerts.LIVE_ALERTS_PROTOCOL_VALIDATED
    ? 'Live chamber notices are locked until physical protocol validation. Test notification remains available.'
    : chamberAlertConfig.enabled
      ? 'Enabled while this page is open, visible and receiving fresh real readings.'
      : 'Alerts are off.';
}

function setReading(currentId, targetId, probe, nativeUnit) {
  setTextIfChanged(document.querySelector(`#${currentId}`), displayTemperature(
    probe?.current_c, probe?.current_f, nativeUnit,
  ));
  setTextIfChanged(document.querySelector(`#${targetId}`), displayTemperature(
    probe?.target_c, probe?.target_f, nativeUnit,
  ));
}

function renderCookTimer(now = Date.now()) {
  if (cookTimerDeadline === null) {
    setTextIfChanged(cookTimerStatus, cookTimerFinishedAnnounced ? 'Timer finished' : 'No local timer running');
    return;
  }
  const remainingSeconds = Math.max(0, Math.ceil((cookTimerDeadline - now) / 1000));
  if (remainingSeconds === 0) {
    setTextIfChanged(cookTimerStatus, 'Timer finished');
    if (!cookTimerFinishedAnnounced) {
      cookTimerFinishedAnnounced = true;
      cookTimerDeadline = null;
      notifyCookTimerFinished();
    }
    return;
  }
  const hours = Math.floor(remainingSeconds / 3600);
  const minutes = Math.floor((remainingSeconds % 3600) / 60);
  const seconds = remainingSeconds % 60;
  const formatted = hours > 0
    ? `${hours}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
    : `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
  setTextIfChanged(cookTimerStatus, `${formatted} remaining`);
}

function recordTemperatureSample(payload, now = Date.now()) {
  const source = payload?.demo === true ? 'demo' : payload?.source || 'unknown';
  if (graphSource !== null && source !== graphSource) temperatureSamples = [];
  graphSource = source;
  if (now - lastGraphSampleAt < 5000) return;
  const reading = window.OpenAkornSessionHistory.isFreshRealReading(payload) ? payload.reading : null;
  const sample = { time: now, values: {} };
  for (const [key, field] of [['pit', 'pit'], ['probe1', 'probe1'], ['probe2', 'probe2']]) {
    const item = reading?.[field];
    sample.values[key] = {
      current: Number.isFinite(item?.current_c) ? item.current_c : null,
      target: Number.isFinite(item?.target_c) ? item.target_c : null,
    };
  }
  temperatureSamples.push(sample);
  if (temperatureSamples.length > 720) temperatureSamples.shift();
  lastGraphSampleAt = now;
}

function archiveGraphSamples() {
  const selected = cookSessions.list().find((session) => session.id === selectedSessionId);
  if (!selected) return null;
  return selected.samples.map((sample) => ({
    time: selected.startedAt + sample.offsetMs,
    values: sample.values,
  }));
}

function renderCookSessions() {
  if (!sessionList) return;
  const sessions = cookSessions.list().reverse();
  if (selectedSessionId && !sessions.some((session) => session.id === selectedSessionId)) {
    selectedSessionId = null;
    temperatureGraphNote.textContent = '°C · vertical axis scales to recorded temperatures. Gaps stay visible.';
    showLiveGraph.hidden = true;
  }
  if (!cookSessions.storageAvailable()) {
    sessionStorageNote.textContent = 'Browser storage is unavailable. Sessions remain in page memory only and will be lost when the page closes.';
  }
  sessionList.replaceChildren();
  if (sessions.length === 0) {
    const empty = document.createElement('li');
    empty.textContent = 'No recorded sessions yet. A session begins when fresh real grill readings arrive.';
    sessionList.append(empty);
  } else {
    for (const session of sessions) {
      const item = document.createElement('li');
      const button = document.createElement('button');
      const started = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
        .format(new Date(session.startedAt));
      const elapsed = Math.max(0, (session.endedAt ?? Date.now()) - session.startedAt);
      const minutes = Math.floor(elapsed / 60_000);
      const duration = minutes >= 60 ? `${Math.floor(minutes / 60)}h ${minutes % 60}m` : `${minutes} min`;
      const connection = session.source === 'tcp' ? 'Wi-Fi' : 'Bluetooth';
      button.type = 'button';
      button.textContent = `View graph · ${started} · ${connection} · ${duration} · ${session.samples.length} samples`;
      button.setAttribute('aria-pressed', String(selectedSessionId === session.id));
      button.addEventListener('click', () => {
        selectedSessionId = session.id;
        temperatureGraphNote.textContent = 'Archived cook graph · °C axis scales to recorded temperatures; samples about once a minute. Gaps stay visible.';
        showLiveGraph.hidden = false;
        renderCookSessions();
        drawTemperatureChart();
      });
      item.append(button);
      sessionList.append(item);
    }
  }
  clearSessionHistory.disabled = sessions.length === 0;
  exportSessionHistory.disabled = sessions.length === 0;
}

function exportCookSessions() {
  const sessions = cookSessions.list();
  if (!sessions.length) return;
  const csv = window.OpenAkornSessionHistory.toCsv(sessions);
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = `open-akorn-sessions-${new Date().toISOString().slice(0, 16).replace(/[:T]/g, '-')}.csv`;
  document.body.append(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function drawTemperatureChart() {
  const canvas = temperatureChart;
  const context = canvas.getContext('2d');
  const archivedSamples = archiveGraphSamples();
  const graphSamples = archivedSamples || temperatureSamples;
  const axisValues = graphSamples.flatMap((sample) => ['pit', 'probe1', 'probe2']
    .flatMap((channel) => [sample.values[channel].current, sample.values[channel].target]));
  const graphRange = window.OpenAkornTemperatureDisplay.graphRange(axisValues);
  const bounds = canvas.getBoundingClientRect();
  const ratio = Math.max(1, window.devicePixelRatio || 1);
  const width = Math.max(1, bounds.width);
  const height = Math.max(180, bounds.height);
  if (canvas.width !== Math.round(width * ratio) || canvas.height !== Math.round(height * ratio)) {
    canvas.width = Math.round(width * ratio);
    canvas.height = Math.round(height * ratio);
  }
  context.setTransform(ratio, 0, 0, ratio, 0, 0);
  context.clearRect(0, 0, width, height);
  const left = 42; const right = width - 8; const top = 8; const bottom = height - 26;
  context.font = '12px system-ui, sans-serif';
  context.fillStyle = '#5a6259';
  for (let tick = 0; tick <= 4; tick += 1) {
    const fraction = tick / 4;
    const y = top + (bottom - top) * fraction;
    context.strokeStyle = '#dddacf'; context.lineWidth = 1;
    context.beginPath(); context.moveTo(left, y); context.lineTo(right, y); context.stroke();
    const label = Math.round(graphRange.maximumC -
      (graphRange.maximumC - graphRange.minimumC) * fraction);
    context.fillText(`${label}°`, 2, y + 4);
  }
  context.fillText('older', left, height - 5);
  context.fillText('now', right - 22, height - 5);
  if (graphSamples.length < 2) {
    context.fillText('Waiting for fresh samples', left + 8, top + 24);
    canvas.setAttribute('aria-label', archivedSamples
      ? 'Saved cook temperature graph. Fewer than two samples were recorded.'
      : 'Temperature graph. Waiting for fresh samples.');
    return;
  }

  const start = graphSamples[0].time;
  const end = Math.max(start + 1, graphSamples[graphSamples.length - 1].time);
  const definitions = [
    ['pit', 'current', '#244a35', false], ['probe1', 'current', '#a56619', false], ['probe2', 'current', '#356a86', false],
    ['pit', 'target', '#244a35', true], ['probe1', 'target', '#a56619', true], ['probe2', 'target', '#356a86', true],
  ];
  for (const [channel, kind, color, dashed] of definitions) {
    context.strokeStyle = color; context.lineWidth = dashed ? 1.5 : 2.5;
    context.setLineDash(dashed ? [5, 4] : []);
    context.beginPath();
    let started = false; let previousTime = null;
    const maximumGapMs = archivedSamples ? 120_000 : 15_000;
    for (const sample of graphSamples) {
      const value = sample.values[channel][kind];
      if (!Number.isFinite(value) || value < 0 || value > 400 || (previousTime !== null && sample.time - previousTime > maximumGapMs)) {
        if (started) context.stroke();
        context.beginPath(); started = false;
      } else {
        const x = left + (right - left) * (sample.time - start) / (end - start);
        const y = bottom - (bottom - top) *
          (value - graphRange.minimumC) / (graphRange.maximumC - graphRange.minimumC);
        if (!started) { context.moveTo(x, y); started = true; } else context.lineTo(x, y);
      }
      previousTime = sample.time;
    }
    if (started) context.stroke();
  }
  context.setLineDash([]);
  const latest = graphSamples[graphSamples.length - 1].values;
  const summary = ['pit', 'probe1', 'probe2'].map((key) => `${key} ${latest[key].current === null ? 'unavailable' : `${latest[key].current.toFixed(1)} °C`}`).join(', ');
  canvas.setAttribute('aria-label', `${archivedSamples ? 'Saved cook' : 'Temperature'} graph, ${archivedSamples ? 'archived session' : 'current page session'}. Vertical scale ${graphRange.minimumC} to ${graphRange.maximumC} degrees Celsius. ${summary}. Dashed lines show reported targets.`);
}

function openLidContext(payload) {
  const reading = payload?.reading;
  const generation = Number.isSafeInteger(payload?.connection_generation) ? payload.connection_generation : 0;
  return {
    generation,
    profileKey: `demo:${generation}`,
    unit: reading?.native_unit,
    targetC: reading?.pit?.target_c,
    pitC: reading?.pit?.current_c,
    previousFanMode: reading?.fan_mode,
    previousFanPercent: reading?.fan_percent,
    alarmActive: reading?.alarm === true,
  };
}

function canStartOpenLidSimulation(payload) {
  const context = openLidContext(payload);
  return (payload?.demo === true || payload?.source === 'demo') && payload?.state === 'live' &&
    context.previousFanMode === 'auto' && ['celsius', 'fahrenheit'].includes(context.unit) &&
    Number.isFinite(context.pitC) && Number.isFinite(context.targetC) && !context.alarmActive;
}

function cancelOpenLidSimulation(resetState) {
  if (openLidSimulationTimer !== null) clearTimeout(openLidSimulationTimer);
  openLidSimulationTimer = null;
  openLidSimulationRunning = false;
  openLidSimulationContext = null;
  openLidSimulationTemperatures = [];
  openLidSimulationIndex = 0;
  if (resetState) openLidSimulation.reset();
}

function openLidSimulationMessage() {
  switch (openLidSimulation.state) {
    case 'WATCHING': return `Watching synthetic samples. Previous fan report: ${openLidSimulation.previousFanMode || 'unknown'}.`;
    case 'POSSIBLE_OPEN':
    case 'PAUSE_REQUESTED': return 'Possible lid opening — simulated pause request only.';
    case 'PAUSE_CONFIRMED': return 'Possible opening — simulated pause acknowledged. No controller was contacted.';
    case 'PAUSE_UNKNOWN': return 'Pause acknowledgement is unknown; simulated handback is blocked.';
    case 'RESTORED': return `Possible closure heuristic — simulated handback to previous fan report: ${openLidSimulation.previousFanMode}. Not a live command.`;
    case 'NOT_ELIGIBLE': return 'Not started: this exercise needs a demo-only reported Auto fan, a target and no active alarm.';
    case 'UNKNOWN': return 'Synthetic sample was stale, invalid or changed context. Simulated fan state is unknown; no handback.';
    case 'OVERRIDDEN': return 'Operator changed the simulated fan report. Automatic handback is cancelled.';
    case 'LINK_LOST': return 'Demo connection ended. Simulated fan state is unknown; no handback.';
    case 'ALARM_ACTIVE': return 'An alarm is active in the simulation. It remains independent; Open Lid Mode is blocked.';
    default: return 'No simulated event. Start this demo only to view candidate transitions.';
  }
}

function renderOpenLidSimulation(payload, isDemo) {
  openLidSimulationSection.hidden = !isDemo;
  if (!isDemo) {
    if (openLidSimulationRunning || openLidSimulation.state !== 'IDLE') cancelOpenLidSimulation(true);
    return;
  }
  openLidSimulationStatus.textContent = openLidSimulationMessage();
  const canStart = canStartOpenLidSimulation(payload) && !openLidSimulationRunning;
  openLidRunSimulationButton.disabled = !canStart;
  openLidUnknownAckButton.disabled = !canStart;
  openLidResetSimulationButton.disabled = !openLidSimulationRunning && openLidSimulation.state === 'IDLE';
}

function stopOpenLidSimulationForContext(payload) {
  if (!openLidSimulationRunning) return false;
  const isDemo = payload?.demo === true || payload?.source === 'demo';
  if (!isDemo) {
    openLidSimulation.loseConnection();
  } else {
    const current = openLidContext(payload);
    const started = openLidSimulationContext;
    const elapsedMillis = (openLidSimulationIndex + 1) * 1000;
    if (current.alarmActive) {
      openLidSimulation.observe({ ...started, elapsedMillis, pitC: started.pitC, fresh: true, connected: true, alarmActive: true });
    } else if (payload?.state !== 'live' || !Number.isFinite(current.pitC)) {
      openLidSimulation.observe({ ...started, elapsedMillis, fresh: false, connected: true });
    } else if (current.previousFanMode !== started.previousFanMode ||
        current.previousFanPercent !== started.previousFanPercent) {
      if (['POSSIBLE_OPEN', 'PAUSE_REQUESTED', 'PAUSE_CONFIRMED', 'PAUSE_UNKNOWN'].includes(openLidSimulation.state)) {
        openLidSimulation.operatorOverride();
      } else {
        openLidSimulation.reset();
      }
    } else if (current.generation !== started.generation || current.profileKey !== started.profileKey ||
        current.unit !== started.unit || !Number.isFinite(current.targetC) ||
        Math.abs(current.targetC - started.targetC) > 0.01) {
      openLidSimulation.observe({ ...current, elapsedMillis, fresh: true, connected: true });
    } else {
      return false;
    }
  }
  cancelOpenLidSimulation(false);
  return true;
}

function startOpenLidSimulation(acknowledged) {
  if (!canStartOpenLidSimulation(latestStatusPayload)) return;
  cancelOpenLidSimulation(true);
  const context = openLidContext(latestStatusPayload);
  const state = openLidSimulation.begin(context);
  if (state !== 'WATCHING') {
    renderOpenLidSimulation(latestStatusPayload, true);
    return;
  }
  openLidSimulationContext = context;
  openLidSimulationTemperatures = [context.pitC, context.pitC - 1, context.pitC - 2,
    context.pitC - 3, context.pitC - 4, context.pitC - 3, context.pitC - 2, context.pitC - 1];
  openLidSimulationAcknowledged = acknowledged;
  openLidSimulationRunning = true;

  const playNext = () => {
    if (stopOpenLidSimulationForContext(latestStatusPayload)) {
      const current = latestStatusPayload;
      renderOpenLidSimulation(current, current?.demo === true || current?.source === 'demo');
      return;
    }
    const sample = {
      elapsedMillis: (openLidSimulationIndex + 1) * 1000,
      pitC: openLidSimulationTemperatures[openLidSimulationIndex],
      profileKey: openLidSimulationContext.profileKey,
      unit: openLidSimulationContext.unit,
      targetC: openLidSimulationContext.targetC,
      fresh: true,
      connected: true,
      alarmActive: false,
    };
    if (openLidSimulation.observe(sample) === 'POSSIBLE_OPEN') {
      openLidSimulation.requestSimulatedPause();
      openLidSimulation.reportSimulatedPause(openLidSimulationAcknowledged);
    }
    openLidSimulationIndex += 1;
    if (openLidSimulation.state === 'PAUSE_UNKNOWN' || openLidSimulation.state === 'RESTORED' ||
        openLidSimulationIndex >= openLidSimulationTemperatures.length) {
      openLidSimulationRunning = false;
      openLidSimulationTimer = null;
    } else {
      openLidSimulationTimer = setTimeout(playNext, 900);
    }
    renderOpenLidSimulation(latestStatusPayload, true);
  };
  playNext();
}

function renderStatus(payload) {
  latestStatusPayload = payload;
  grillProfilesSection.hidden = payload?.profile_switching_available !== true;
  updateBleScannerVisibility();
  const generation = Number.isSafeInteger(payload?.connection_generation) ? payload.connection_generation : null;
  if (generation !== null && lastConnectionGeneration !== null && generation !== lastConnectionGeneration) {
    cancelOpenLidSimulation(true);
    temperatureSamples = [];
    lastGraphSampleAt = 0;
    selectedSessionId = null;
    showLiveGraph.hidden = true;
    chamberAlertTracker.reset();
    probeTargetAlertTracker.reset();
    pitTargetAlertTracker.reset();
    lastChamberSampleSequence = null;
    temperatureGraphNote.textContent = '°C · vertical axis scales to recorded temperatures. Gaps stay visible.';
  }
  if (generation !== null) lastConnectionGeneration = generation;
  const state = payload?.state || 'unavailable';
  const isDemo = payload?.demo === true || payload?.source === 'demo';
  stopOpenLidSimulationForContext(payload);
  renderOpenLidSimulation(payload, isDemo);
  const hasReportedReading = state === 'live' && Boolean(payload?.reading);
  const live = window.OpenAkornSessionHistory.isFreshRealReading(payload);
  const simulationReading = isDemo && hasReportedReading;
  const showReading = live || simulationReading;
  const stale = !isDemo && (state === 'stale' || (state === 'live' && !live));
  demoBanner.hidden = !isDemo;
  stateDot.className = `state-dot${showReading ? ' live' : stale || state === 'unavailable' || state === 'disconnected' ? ' problem' : ''}`;
  setTextIfChanged(statusText, isDemo ? 'SIMULATION' : live ? 'Live status received' : stale ? 'Reading is stale or unverified' : state === 'disconnected' ? 'Disconnected' : 'Waiting for local gateway');
  const nativeUnit = showReading ? payload.reading.native_unit : null;
  const reportedUnit = nativeUnit === 'celsius' ? 'Celsius' : nativeUnit === 'fahrenheit' ? 'Fahrenheit' : 'unknown';
  setTextIfChanged(detailText, isDemo
    ? 'Fixture data only. No grill is connected.'
    : live
      ? `Unverified hardware telemetry · controller reports ${reportedUnit}; dashboard displays ${preferredDisplayUnit === 'fahrenheit' ? 'Fahrenheit' : 'Celsius'} · monitoring only`
      : stale
        ? 'No fresh reading is shown. The last reading is too old or its freshness is unverified.'
        : 'No fresh reading is shown. Check the local monitor connection.');
  setTextIfChanged(ageText, !isDemo && Number.isFinite(payload?.age_seconds) && payload.age_seconds >= 0
    ? `${Math.floor(payload.age_seconds)}s ago` : '—');

  const reading = showReading ? payload.reading : null;
  setTextIfChanged(document.querySelector('#pitCurrent'), displayTemperature(
    reading?.pit?.current_c, reading?.pit?.current_f, nativeUnit,
  ));
  setTextIfChanged(document.querySelector('#pitTarget'), displayTemperature(
    reading?.pit?.target_c, reading?.pit?.target_f, nativeUnit,
  ));
  setTextIfChanged(document.querySelector('#pitUnit'), displayUnitSuffix());
  document.querySelectorAll('.temperature-unit').forEach((element) => setTextIfChanged(element, displayUnitSuffix()));
  setReading('probe1Current', 'probe1Target', reading?.probe1, nativeUnit);
  setReading('probe2Current', 'probe2Target', reading?.probe2, nativeUnit);
  setTextIfChanged(document.querySelector('#fanStatus'), reading?.fan_mode
    ? reading.fan_mode === 'manual' && typeof reading.fan_percent === 'number'
      ? `Manual · ${reading.fan_percent}% reported`
      : `${reading.fan_mode} reported`
    : Number.isInteger(reading?.fan_raw)
      ? `Unclassified raw setting 0x${reading.fan_raw.toString(16).padStart(4, '0').toUpperCase()} · meaning unverified`
      : 'Unknown');
  const timerMinutes = reading?.controller_timer_minutes;
  const controllerTimer = Number.isInteger(timerMinutes) && timerMinutes >= 0
    ? `${String(Math.floor(timerMinutes / 60)).padStart(2, '0')}:${String(timerMinutes % 60).padStart(2, '0')} reported`
    : reading?.timer_raw?.toLowerCase() === '1000'
      ? 'Not set (APK-derived)'
      : 'Not reported';
  setTextIfChanged(document.querySelector('#controllerTimerStatus'), controllerTimer);
  const alarm = document.querySelector('#alarmStatus');
  setTextIfChanged(alarm, reading?.alarm === true ? 'Active' : reading?.alarm === false ? 'Inactive' : 'Unknown');
  alarm.classList.toggle('alarm', Boolean(reading?.alarm));
  const controllerCode = reading?.controller_error_code;
  setTextIfChanged(document.querySelector('#controllerMessageStatus'), controllerCode
    ? `${controllerCode} reported`
    : 'Not reported');
  const controllerMessageHelp = document.querySelector('#controllerMessageHelp');
  const guidance = window.OpenAkornControllerMessageHelp.guidanceFor(controllerCode);
  controllerMessageHelp.hidden = !guidance;
  setTextIfChanged(controllerMessageHelp, guidance || '');
}

function renderSavedGrillProfiles() {
  const profiles = grillProfileStore.list();
  const selected = savedGrillProfile.value;
  savedGrillProfile.replaceChildren(new Option('Choose a saved grill', ''));
  for (const profile of profiles) {
    const transport = profile.transport === 'tcp' ? 'Wi-Fi' : 'Bluetooth';
    savedGrillProfile.add(new Option(`${profile.label} · ${transport} · ${profile.endpoint}`, profile.id));
  }
  if (profiles.some((profile) => profile.id === selected)) savedGrillProfile.value = selected;
  connectGrillProfile.disabled = !savedGrillProfile.value;
  forgetGrillProfile.disabled = !savedGrillProfile.value;
  saveGrillProfile.disabled = profiles.length >= grillProfileStore.maxProfiles;
}

function updateBleScannerVisibility() {
  const profileSwitchingAvailable = latestStatusPayload?.profile_switching_available === true;
  const bleSelected = grillProfileTransport.value === 'ble';
  const wifiActive = latestStatusPayload?.source === 'tcp';
  bleScanner.hidden = !bleSelected || !profileSwitchingAvailable;
  scanBleGrills.disabled = bleScanInProgress || !wifiActive;
  if (bleScanner.hidden) {
    bleScanResults.replaceChildren();
    return;
  }
  if (bleScanInProgress) return;
  if (!wifiActive) {
    bleScanResults.replaceChildren();
    bleScanStatus.textContent = 'Bluetooth monitoring is active. Switch to Wi-Fi before scanning for nearby names.';
  } else if (bleScanStatus.textContent.startsWith('Bluetooth monitoring is active.')) {
    bleScanStatus.textContent = 'Scans for nearby Akorn-* names only. Finding a grill does not connect.';
  }
}

function selectedGrillProfile() {
  return grillProfileStore.list().find((profile) => profile.id === savedGrillProfile.value) || null;
}

savedGrillProfile.addEventListener('change', () => {
  const profile = selectedGrillProfile();
  if (!profile) return;
  grillProfileName.value = profile.label;
  grillProfileTransport.value = profile.transport;
  grillProfileEndpoint.value = profile.endpoint;
  grillProfileEndpoint.placeholder = profile.transport === 'tcp' ? '192.168.1.50' : 'Akorn-EXACT-NAME';
  updateBleScannerVisibility();
  renderSavedGrillProfiles();
});

grillProfileTransport.addEventListener('change', () => {
  grillProfileEndpoint.placeholder = grillProfileTransport.value === 'tcp' ? '192.168.1.50' : 'Akorn-EXACT-NAME';
  if (grillProfileTransport.value === 'ble' && latestStatusPayload?.source === 'tcp' && !bleScanInProgress) {
    bleScanStatus.textContent = 'Scans for nearby Akorn-* names only. Finding a grill does not connect.';
  }
  updateBleScannerVisibility();
});

scanBleGrills.addEventListener('click', async () => {
  if (grillProfileTransport.value !== 'ble' || latestStatusPayload?.profile_switching_available !== true ||
      latestStatusPayload?.source !== 'tcp' || bleScanInProgress) return;
  bleScanInProgress = true;
  scanBleGrills.disabled = true;
  bleScanResults.replaceChildren();
  bleScanStatus.textContent = 'Scanning for five seconds. No device connection or pairing is started.';
  try {
    const response = await fetch('/api/ble/scan', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
      cache: 'no-store',
    });
    if (response.status === 501) throw new Error('BLE discovery needs the optional Bleak package on this computer.');
    if (response.status === 409) throw new Error('Bluetooth discovery is paused during Bluetooth monitoring or another profile action. Switch to Wi-Fi and try again.');
    if (!response.ok) throw new Error('Bluetooth scan failed. Check the adapter, permissions, and nearby app connections.');
    const payload = await response.json();
    const devices = Array.isArray(payload?.devices)
      ? payload.devices.filter((name) => typeof name === 'string' && /^Akorn-[A-Za-z0-9._-]{1,64}$/.test(name))
      : [];
    if (devices.length === 0) {
      bleScanStatus.textContent = 'No nearby Akorn-* names found. Check that the controller is on and Bluetooth is available.';
      return;
    }
    bleScanStatus.textContent = `Found ${devices.length} nearby grill${devices.length === 1 ? '' : 's'}. Select one to fill the name; it will not connect.`;
    for (const name of devices) {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = `Use ${name}`;
      button.addEventListener('click', () => {
        grillProfileEndpoint.value = name;
        bleScanStatus.textContent = `${name} filled in only. Save or connect explicitly when ready.`;
      });
      bleScanResults.append(button);
    }
  } catch (error) {
    bleScanStatus.textContent = error instanceof Error ? error.message : 'Bluetooth scan failed.';
  } finally {
    bleScanInProgress = false;
    updateBleScannerVisibility();
  }
});

updateBleScannerVisibility();

saveGrillProfile.addEventListener('click', () => {
  try {
    const id = globalThis.crypto?.randomUUID?.().replaceAll('-', '') || `${Date.now()}-${Math.random().toString(16).slice(2)}`;
    const profile = grillProfileStore.add({
      id,
      label: grillProfileName.value,
      transport: grillProfileTransport.value,
      endpoint: grillProfileEndpoint.value,
    });
    renderSavedGrillProfiles();
    savedGrillProfile.value = profile.id;
    renderSavedGrillProfiles();
    grillProfileStatus.textContent = 'Saved in this browser only. It has not connected.';
  } catch (error) {
    grillProfileStatus.textContent = error instanceof Error ? error.message : 'Could not save this profile.';
  }
});

connectGrillProfile.addEventListener('click', async () => {
  const profile = selectedGrillProfile();
  if (!profile || latestStatusPayload?.profile_switching_available !== true) return;
  connectGrillProfile.disabled = true;
  grillProfileStatus.textContent = 'Closing the previous read-only connection and opening the selected grill…';
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 15_000);
  try {
    const response = await fetch('/api/profile', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ transport: profile.transport, endpoint: profile.endpoint }),
      signal: controller.signal,
      cache: 'no-store',
    });
    if (!response.ok) throw new Error(response.status === 403
      ? 'Profile switching was rejected by the local-origin check.'
      : 'Could not switch the local read-only connection.');
    grillProfileStatus.textContent = 'Selected. Waiting for fresh status from this grill…';
  } catch (error) {
    grillProfileStatus.textContent = error?.name === 'AbortError'
      ? 'Switch timed out. Check connection status before trying again.'
      : error instanceof Error ? error.message : 'Could not switch the local read-only connection.';
  } finally {
    clearTimeout(timeout);
    renderSavedGrillProfiles();
  }
});

forgetGrillProfile.addEventListener('click', () => {
  const profile = selectedGrillProfile();
  if (!profile) return;
  grillProfileStore.remove(profile.id);
  grillProfileName.value = '';
  grillProfileEndpoint.value = '';
  savedGrillProfile.value = '';
  renderSavedGrillProfiles();
  grillProfileStatus.textContent = 'Removed from this browser. An active gateway connection is unchanged.';
});

async function poll() {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 2500);
  try {
    const response = await fetch('/api/status', { cache: 'no-store', signal: controller.signal });
    if (!response.ok) throw new Error('gateway unavailable');
    const payload = await response.json();
    if (payload.schema_version !== 2) throw new Error('unsupported status schema');
    renderStatus(payload);
    updateProbeTargetAlerts(payload);
    updatePitTargetAlerts(payload);
    updateChamberDriftAlerts(payload);
    recordTemperatureSample(payload);
    if (cookSessions.record(payload)) renderCookSessions();
  } catch (_error) {
    const payload = { schema_version: 2, state: 'unavailable', reading: null, demo: false, source: graphSource || 'unknown' };
    renderStatus(payload);
    updateProbeTargetAlerts(payload);
    updatePitTargetAlerts(payload);
    updateChamberDriftAlerts(payload);
    recordTemperatureSample(payload);
    if (cookSessions.record(payload)) renderCookSessions();
  } finally {
    clearTimeout(timeout);
    renderCookTimer();
    drawTemperatureChart();
    setTimeout(poll, 1200);
  }
}

openLidRunSimulationButton.addEventListener('click', () => startOpenLidSimulation(true));
openLidUnknownAckButton.addEventListener('click', () => startOpenLidSimulation(false));
openLidResetSimulationButton.addEventListener('click', () => {
  cancelOpenLidSimulation(true);
  renderOpenLidSimulation(latestStatusPayload, latestStatusPayload?.demo === true || latestStatusPayload?.source === 'demo');
});

cookTimerForm.addEventListener('submit', (event) => {
  event.preventDefault();
  const minutes = Number(cookTimerMinutes.value);
  if (!Number.isInteger(minutes) || minutes < 1 || minutes > 1440) {
    cookTimerMinutes.setCustomValidity('Enter a whole number from 1 to 1440 minutes.');
    cookTimerMinutes.reportValidity();
    return;
  }
  cookTimerMinutes.setCustomValidity('');
  cookTimerDeadline = Date.now() + minutes * 60_000;
  cookTimerFinishedAnnounced = false;
  renderCookTimer();
});

enableTimerNotifications.addEventListener('click', async () => {
  if (typeof Notification === 'undefined') return;
  try {
    timerNotificationsEnabled = await Notification.requestPermission() === 'granted';
  } catch (_error) {
    timerNotificationsEnabled = false;
  }
  renderTimerNotificationControl();
});

enableProbeTargetAlerts.addEventListener('click', async () => {
  if (typeof Notification === 'undefined') return;
  if (probeTargetAlertsEnabled) {
    probeTargetAlertsEnabled = false;
    if (sessionStorage) {
      try { sessionStorage.setItem('open-akorn-probe-target-alerts-v1', 'false'); } catch (_error) {}
    }
    probeTargetAlertTracker.reset();
    renderProbeTargetAlertControl();
    return;
  }
  try {
    probeTargetAlertsEnabled = await Notification.requestPermission() === 'granted';
  } catch (_error) {
    probeTargetAlertsEnabled = false;
  }
  if (sessionStorage) {
    try { sessionStorage.setItem('open-akorn-probe-target-alerts-v1', String(probeTargetAlertsEnabled)); } catch (_error) {}
  }
  probeTargetAlertTracker.reset();
  renderProbeTargetAlertControl();
});

enablePitTargetAlert.addEventListener('click', async () => {
  if (typeof Notification === 'undefined') return;
  if (pitTargetAlertsEnabled) {
    pitTargetAlertsEnabled = false;
  } else {
    try {
      pitTargetAlertsEnabled = await Notification.requestPermission() === 'granted';
    } catch (_error) {
      pitTargetAlertsEnabled = false;
    }
  }
  try { localStorage?.setItem('open-akorn-pit-target-alerts-v1', String(pitTargetAlertsEnabled)); } catch (_error) {}
  pitTargetAlertTracker.reset();
  renderPitTargetAlertControl();
});

cancelCookTimer.addEventListener('click', () => {
  cookTimerDeadline = null;
  cookTimerFinishedAnnounced = false;
  renderCookTimer();
});

clearSessionHistory.addEventListener('click', () => {
  if (!window.confirm('Delete all cook sessions saved in this browser on this device?')) return;
  cookSessions.clear();
  selectedSessionId = null;
  temperatureGraphNote.textContent = '°C · vertical axis scales to recorded temperatures. Gaps stay visible.';
  showLiveGraph.hidden = true;
  renderCookSessions();
  drawTemperatureChart();
});

exportSessionHistory.addEventListener('click', exportCookSessions);

showLiveGraph.addEventListener('click', () => {
  selectedSessionId = null;
  temperatureGraphNote.textContent = '°C · vertical axis scales to recorded temperatures. Gaps stay visible.';
  showLiveGraph.hidden = true;
  renderCookSessions();
  drawTemperatureChart();
});

renderTimerNotificationControl();
renderSavedGrillProfiles();
displayUnitPreference.value = preferredDisplayUnit;
displayUnitPreference.addEventListener('change', () => {
  preferredDisplayUnit = displayUnitPreference.value === 'fahrenheit' ? 'fahrenheit' : 'celsius';
  try { localStorage?.setItem(`open-akorn-display-unit-v1:${location.origin}`, preferredDisplayUnit); } catch (_error) {}
  renderStatus(latestStatusPayload);
});
renderChamberAlertConfig();
copyDiagnosticsButton.addEventListener('click', async () => {
  try {
    await navigator.clipboard.writeText(sanitisedDiagnostics(latestStatusPayload));
    diagnosticsStatus.textContent = 'Sanitised diagnostics copied.';
  } catch (_error) {
    diagnosticsStatus.textContent = 'Clipboard unavailable. Use a secure local origin to copy diagnostics.';
  }
});
chamberAlertForm.addEventListener('submit', async (event) => {
  event.preventDefault();
  const candidate = {
    highC: Number(document.querySelector('#chamberHighC').value),
    lowC: Number(document.querySelector('#chamberLowC').value),
    dwellSeconds: Number(document.querySelector('#chamberDwellSeconds').value),
    hysteresisC: Number(document.querySelector('#chamberHysteresisC').value),
  };
  if (!window.OpenAkornChamberDriftAlerts.validConfig(candidate)) {
    chamberAlertStatus.textContent = 'Choose valid thresholds with at least 1 °C between them and hysteresis that leaves a rearm band.';
    return;
  }
  candidate.enabled = chamberAlertEnabledInput.checked && window.OpenAkornChamberDriftAlerts.LIVE_ALERTS_PROTOCOL_VALIDATED;
  if (candidate.enabled && typeof Notification !== 'undefined' && Notification.permission === 'default') {
    try { await Notification.requestPermission(); } catch (_error) {}
  }
  chamberAlertConfig = candidate;
  chamberAlertTracker.reset();
  try { localStorage?.setItem('open-akorn-chamber-alerts-v1', JSON.stringify(chamberAlertConfig)); } catch (_error) {}
  renderChamberAlertConfig();
  if (chamberAlertConfig.enabled && (typeof Notification === 'undefined' || Notification.permission !== 'granted')) {
    chamberAlertStatus.textContent = 'Saved, but browser notifications are unavailable or blocked.';
  }
});
document.querySelector('#testChamberAlert').addEventListener('click', async () => {
  if (typeof Notification === 'undefined') { chamberAlertStatus.textContent = 'Notifications are unavailable in this browser.'; return; }
  try {
    if (Notification.permission === 'default') await Notification.requestPermission();
    if (Notification.permission !== 'granted') { chamberAlertStatus.textContent = 'Allow notifications in browser settings, then try again.'; return; }
    const registration = await navigator.serviceWorker.ready;
    await registration.showNotification('Open-Akorn test notification', {
      body: 'TEST ONLY — notification delivery works in this browser. No grill condition was detected.',
      icon: '/icon-192.png', tag: 'open-akorn-test-notification',
    });
    chamberAlertStatus.textContent = 'Test notification sent by this browser.';
  } catch (_error) { chamberAlertStatus.textContent = 'Test notification could not be sent.'; }
});
try { probeTargetAlertsEnabled = sessionStorage?.getItem('open-akorn-probe-target-alerts-v1') === 'true' && typeof Notification !== 'undefined' && Notification.permission === 'granted'; } catch (_error) {}
renderProbeTargetAlertControl();
renderPitTargetAlertControl();

window.addEventListener('beforeinstallprompt', (event) => {
  event.preventDefault();
  installPrompt = event;
  installButton.hidden = false;
});

installButton.addEventListener('click', async () => {
  if (!installPrompt) return;
  installPrompt.prompt();
  await installPrompt.userChoice;
  installPrompt = null;
  installButton.hidden = true;
});

if ('serviceWorker' in navigator && window.isSecureContext) {
  navigator.serviceWorker.register('/service-worker.js').catch(() => {});
}

window.addEventListener('resize', drawTemperatureChart);
window.addEventListener('pagehide', () => cookSessions.finish());

renderCookSessions();
poll();
