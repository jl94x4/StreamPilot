/**
 * Weather for the TV screensaver. The place comes from the internet connection (no typing on a remote),
 * the forecast from Open-Meteo. Only a rounded coordinate pair is sent. Both answers are cached on the
 * device so the screensaver never waits on the network, and a failure simply hides the weather.
 */
export type WeatherKind = 'clear' | 'clearNight' | 'partly' | 'partlyNight' | 'cloud' | 'fog' | 'drizzle' | 'rain' | 'snow' | 'storm';
export type WeatherDay = { kind: WeatherKind; hi: number; lo: number; label: string };
export type WeatherNow = {
    city: string;
    tempC: number;
    kind: WeatherKind;
    text: string;
    hiC: number;
    loC: number;
    days: WeatherDay[];
    at: number;
    /** The city typed in Settings this was fetched for ('' = found from the connection). */
    q: string;
};

const WEATHER_KEY = 'smp-ss-weather-v1';
const PLACE_KEY = 'smp-ss-place-v1';
const WEATHER_TTL = 30 * 60_000;
const PLACE_TTL = 24 * 3600_000;

const readCache = <T,>(key: string): T | null => {
    try { return JSON.parse(window.localStorage.getItem(key) || 'null') as T | null; } catch { return null; }
};
const writeCache = (key: string, value: unknown) => {
    try { window.localStorage.setItem(key, JSON.stringify(value)); } catch { /* storage blocked */ }
};

const kindFor = (code: number, day: boolean): { kind: WeatherKind; text: string } => {
    if (code === 0) return { kind: day ? 'clear' : 'clearNight', text: day ? 'Sunny' : 'Clear' };
    if (code === 1 || code === 2) return { kind: day ? 'partly' : 'partlyNight', text: 'Partly cloudy' };
    if (code === 3) return { kind: 'cloud', text: 'Cloudy' };
    if (code === 45 || code === 48) return { kind: 'fog', text: 'Foggy' };
    if (code >= 51 && code <= 57) return { kind: 'drizzle', text: 'Drizzle' };
    if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return { kind: 'rain', text: 'Rain' };
    if ((code >= 71 && code <= 77) || code === 85 || code === 86) return { kind: 'snow', text: 'Snow' };
    if (code >= 95) return { kind: 'storm', text: 'Thunderstorm' };
    return { kind: 'cloud', text: 'Cloudy' };
};

const fetchJson = async (url: string): Promise<any> => {
    const ctl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    const timer = window.setTimeout(() => ctl?.abort(), 9000);
    try {
        const res = await fetch(url, { signal: ctl?.signal });
        if (!res.ok) throw new Error(String(res.status));
        return await res.json();
    } finally {
        window.clearTimeout(timer);
    }
};

type Place = { lat: number; lon: number; city: string; at: number; q: string };

const loadPlace = async (query: string): Promise<Place | null> => {
    const q = query.trim();
    const stored = readCache<Place>(PLACE_KEY);
    const cached = stored && (stored.q || '') === q ? stored : null;
    if (cached && Date.now() - cached.at < PLACE_TTL) return cached;
    try {
        if (q) {
            const geo = await fetchJson(`https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(q)}&count=1&language=en&format=json`);
            const hit = geo?.results?.[0];
            if (!hit || typeof hit.latitude !== 'number') return null;
            const place = {
                lat: Math.round(hit.latitude * 100) / 100,
                lon: Math.round(hit.longitude * 100) / 100,
                city: String(hit.name || q).trim(),
                at: Date.now(),
                q,
            };
            writeCache(PLACE_KEY, place);
            return place;
        }
        const data = await fetchJson('https://ipwho.is/?fields=success,latitude,longitude,city');
        if (data && data.success !== false && typeof data.latitude === 'number') {
            const place = {
                lat: Math.round(data.latitude * 10) / 10,
                lon: Math.round(data.longitude * 10) / 10,
                city: String(data.city || '').trim(),
                at: Date.now(),
                q: '',
            };
            writeCache(PLACE_KEY, place);
            return place;
        }
    } catch { /* offline or blocked */ }
    return cached;
};

let inflight: Promise<WeatherNow | null> | null = null;
let inflightCity = '';

/** Cached weather (even if a little old) or null. Never waits on the network. */
export const cachedWeather = (city = ''): WeatherNow | null => {
    const row = readCache<WeatherNow>(WEATHER_KEY);
    return row && (row.q || '') === city.trim() ? row : null;
};

/** Fresh weather when the cache is older than half an hour; otherwise the cache. */
export const loadWeather = (city = ''): Promise<WeatherNow | null> => {
    const cached = cachedWeather(city);
    if (cached && Date.now() - cached.at < WEATHER_TTL) return Promise.resolve(cached);
    if (inflight && inflightCity === city) return inflight;
    inflightCity = city;
    inflight = (async () => {
        try {
            const place = await loadPlace(city);
            if (!place) return cached;
            const url = `https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}`
                + '&current=temperature_2m,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min'
                + '&timezone=auto&forecast_days=3';
            const data = await fetchJson(url);
            const cur = data?.current;
            const daily = data?.daily;
            if (!cur || !daily || !Array.isArray(daily.time)) return cached;
            const now = kindFor(Number(cur.weather_code), cur.is_day !== 0);
            const days: WeatherDay[] = daily.time.slice(0, 3).map((iso: string, i: number) => {
                const d = new Date(`${iso}T12:00:00`);
                return {
                    kind: kindFor(Number(daily.weather_code[i]), true).kind,
                    hi: Number(daily.temperature_2m_max[i]),
                    lo: Number(daily.temperature_2m_min[i]),
                    label: i === 0 ? 'Today' : d.toLocaleDateString(undefined, { weekday: 'short' }),
                };
            });
            const out: WeatherNow = {
                city: place.city,
                tempC: Number(cur.temperature_2m),
                kind: now.kind,
                text: now.text,
                hiC: days[0]?.hi ?? Number(cur.temperature_2m),
                loC: days[0]?.lo ?? Number(cur.temperature_2m),
                days,
                at: Date.now(),
                q: city.trim(),
            };
            writeCache(WEATHER_KEY, out);
            return out;
        } catch {
            return cached;
        } finally {
            inflight = null;
        }
    })();
    return inflight;
};

const FAHRENHEIT_REGION = /(^|[-_])(US|LR|MM|BS|BZ|KY|PW)$/i;
export const wantsFahrenheit = (unit: 'auto' | 'c' | 'f') => {
    if (unit === 'f') return true;
    if (unit === 'c') return false;
    try { return FAHRENHEIT_REGION.test(navigator.language || ''); } catch { return false; }
};

export const formatTemp = (c: number, fahrenheit: boolean) => `${Math.round(fahrenheit ? c * 9 / 5 + 32 : c)}°`;
