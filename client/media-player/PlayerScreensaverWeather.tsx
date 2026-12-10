import React, { useEffect, useState } from 'react';
import { cachedWeather, formatTemp, loadWeather, wantsFahrenheit, type WeatherKind, type WeatherNow } from './screensaverWeather';
import type { PlayerScreensaverWeather, PlayerScreensaverWeatherUnit } from './playerSettings';

const stroke = { fill: 'none', stroke: 'currentColor', strokeWidth: 1.8, strokeLinecap: 'round', strokeLinejoin: 'round' } as const;
const CLOUD = 'M7 18a4 4 0 0 1-.6-7.96A5.5 5.5 0 0 1 17 9.5a4.25 4.25 0 0 1 .5 8.5z';

export const WeatherIcon: React.FC<{ kind: WeatherKind }> = ({ kind }) => {
    const sun = (
        <>
            <circle cx="12" cy="12" r="4" {...stroke} />
            <path d="M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4" {...stroke} />
        </>
    );
    const cloudUp = <path d={CLOUD} {...stroke} transform="translate(0 -3)" />;
    let body: React.ReactNode;
    switch (kind) {
        case 'clear': body = sun; break;
        case 'clearNight': body = <path d="M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z" {...stroke} />; break;
        case 'partly': body = (
            <>
                <circle cx="8" cy="8" r="3" {...stroke} />
                <path d="M8 2v1.2M2 8h1.2M3.8 3.8l.9.9M12.2 3.8l-.9.9" {...stroke} />
                <path d="M9 20a3.5 3.5 0 0 1-.4-6.98A4.8 4.8 0 0 1 18 14a3.5 3.5 0 0 1 .3 6z" {...stroke} />
            </>
        ); break;
        case 'partlyNight': body = (
            <>
                <path d="M11 3.5A5 5 0 1 0 15.5 9 4 4 0 0 1 11 3.5z" {...stroke} />
                <path d="M9 20a3.5 3.5 0 0 1-.4-6.98A4.8 4.8 0 0 1 18 14a3.5 3.5 0 0 1 .3 6z" {...stroke} />
            </>
        ); break;
        case 'fog': body = (
            <>
                <path d="M7 13a4 4 0 0 1-.4-7.96A5.5 5.5 0 0 1 17 5.5 4.25 4.25 0 0 1 17.5 13" {...stroke} />
                <path d="M4 16.5h16M6 20h12" {...stroke} />
            </>
        ); break;
        case 'drizzle': body = <>{cloudUp}<path d="M9 18.5v1.5M13 18.5v1.5M17 18.5v1.5" {...stroke} /></>; break;
        case 'rain': body = <>{cloudUp}<path d="M8 18l-1 3M12 18l-1 3M16 18l-1 3" {...stroke} /></>; break;
        case 'snow': body = <>{cloudUp}<path d="M8 19.5h.01M12 20.5h.01M16 19.5h.01M10 18h.01M14 18h.01" {...stroke} strokeWidth={2.6} /></>; break;
        case 'storm': body = <>{cloudUp}<path d="M12.5 15l-2.5 4h3l-1.5 3" {...stroke} /></>; break;
        default: body = <path d={CLOUD} {...stroke} />;
    }
    return <svg viewBox="0 0 24 24" className="ss-weather-icon" aria-hidden>{body}</svg>;
};

type Props = {
    style: Exclude<PlayerScreensaverWeather, 'off'>;
    unit: PlayerScreensaverWeatherUnit;
    city?: string;
    /** Sits in a row beside the clock instead of being pinned to a corner. */
    inline?: boolean;
};

/** Bottom-right weather. Reads the cache at once, refreshes it in the background when stale. */
export const PlayerScreensaverWeatherBlock: React.FC<Props> = ({ style, unit, city = '', inline = false }) => {
    const [data, setData] = useState<WeatherNow | null>(() => cachedWeather(city));
    useEffect(() => {
        let cancelled = false;
        const pull = () => { void loadWeather(city).then((next) => { if (!cancelled && next) setData(next); }); };
        pull();
        const id = window.setInterval(pull, 10 * 60_000);
        return () => { cancelled = true; window.clearInterval(id); };
    }, [city]);
    if (!data) return null;
    const f = wantsFahrenheit(unit);
    const t = (c: number) => formatTemp(c, f);

    return (
        <div className={`player-tv-screensaver-weather ss-weather--${style}${inline ? ' ss-weather--inline' : ''}`}>
            {style === 'minimal' ? (
                <>
                    <WeatherIcon kind={data.kind} />
                    <span className="ss-weather-temp">{t(data.tempC)}</span>
                </>
            ) : null}
            {style === 'glass' ? (
                <>
                    <WeatherIcon kind={data.kind} />
                    <div className="ss-weather-col">
                        <span className="ss-weather-temp">{t(data.tempC)}</span>
                        <span className="ss-weather-sub">{data.text}</span>
                        {data.city ? <span className="ss-weather-city">{data.city}</span> : null}
                    </div>
                </>
            ) : null}
            {style === 'badge' ? (
                <div className="ss-weather-badge">
                    <WeatherIcon kind={data.kind} />
                    <span className="ss-weather-temp">{t(data.tempC)}</span>
                </div>
            ) : null}
            {style === 'stacked' ? (
                <>
                    <span className="ss-weather-temp ss-weather-temp--big">{t(data.tempC)}</span>
                    <span className="ss-weather-sub"><WeatherIcon kind={data.kind} />{data.text}</span>
                    <span className="ss-weather-city">{data.city ? `${data.city} · ` : ''}H {t(data.hiC)}  L {t(data.loC)}</span>
                </>
            ) : null}
            {style === 'forecast' ? (
                <>
                    {data.city ? <span className="ss-weather-city">{data.city}</span> : null}
                    <div className="ss-weather-days">
                        {data.days.map((day, i) => (
                            <div key={`${day.label}-${i}`} className="ss-weather-day">
                                <span className="ss-weather-sub">{day.label}</span>
                                <WeatherIcon kind={i === 0 ? data.kind : day.kind} />
                                <span className="ss-weather-temp">{i === 0 ? t(data.tempC) : t(day.hi)}</span>
                                <span className="ss-weather-sub">{t(day.lo)}</span>
                            </div>
                        ))}
                    </div>
                </>
            ) : null}
        </div>
    );
};
