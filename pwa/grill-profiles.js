(function attachGrillProfiles(global) {
  const STORAGE_KEY = 'open-akorn-grill-profiles-v1';
  const MAX_PROFILES = 12;

  function validProfile(profile) {
    if (!profile || typeof profile !== 'object' || typeof profile.id !== 'string' ||
        !/^[a-zA-Z0-9-]{1,64}$/.test(profile.id) || typeof profile.label !== 'string' ||
        profile.label.trim().length < 1 || profile.label.trim().length > 32 || /[\u0000-\u001f\u007f]/.test(profile.label) ||
        typeof profile.endpoint !== 'string') return false;
    const endpoint = profile.endpoint.trim();
    if (profile.transport === 'ble') return /^Akorn-[A-Za-z0-9._-]{1,64}$/.test(endpoint);
    if (profile.transport !== 'tcp') return false;
    const octets = endpoint.split('.');
    if (octets.length !== 4 || octets.some((part) => !/^(0|[1-9]\d{0,2})$/.test(part) || Number(part) > 255)) return false;
    const [a, b] = octets.map(Number);
    return a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168);
  }

  function cleanProfile(profile) {
    if (!validProfile(profile)) return null;
    return {
      id: profile.id,
      label: profile.label.trim(),
      transport: profile.transport,
      endpoint: profile.endpoint.trim(),
    };
  }

  function createProfileStore(storage) {
    let profiles = [];
    try {
      const saved = JSON.parse(storage?.getItem(STORAGE_KEY) || '[]');
      if (Array.isArray(saved)) profiles = saved.map(cleanProfile).filter(Boolean).slice(-MAX_PROFILES);
    } catch (_error) {
      profiles = [];
    }

    function persist() {
      try { storage?.setItem(STORAGE_KEY, JSON.stringify(profiles)); } catch (_error) {}
    }

    return {
      list: () => profiles.map((profile) => ({ ...profile })),
      add(profile) {
        const clean = cleanProfile(profile);
        if (!clean) throw new TypeError('Enter a name and a private Wi-Fi IP or Akorn-* Bluetooth name.');
        if (profiles.length >= MAX_PROFILES) throw new RangeError(`Keep at most ${MAX_PROFILES} saved grills.`);
        if (profiles.some((item) => item.transport === clean.transport && item.endpoint === clean.endpoint)) {
          throw new RangeError('That grill is already saved.');
        }
        profiles.push(clean);
        persist();
        return { ...clean };
      },
      remove(id) {
        const next = profiles.filter((profile) => profile.id !== id);
        if (next.length === profiles.length) return false;
        profiles = next;
        persist();
        return true;
      },
      maxProfiles: MAX_PROFILES,
    };
  }

  global.OpenAkornGrillProfiles = { STORAGE_KEY, MAX_PROFILES, validProfile, cleanProfile, createProfileStore };
  if (typeof module !== 'undefined' && module.exports) module.exports = global.OpenAkornGrillProfiles;
}(globalThis));
