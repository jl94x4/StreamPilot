import React, { useEffect } from 'react';
import { X } from 'lucide-react';
import { createPortal } from 'react-dom';
import { useDiscoverI18n } from './host';
import { portalShield } from './portalShield';
import type { PlayerItem } from './types';

/** The full description of a title (the page itself clips it to a few lines). */
export const PlayerMoreDetails: React.FC<{ item: PlayerItem; onClose: () => void }> = ({ item, onClose }) => {
    const { t } = useDiscoverI18n();

    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };
        const onOverlayClose = () => onClose();
        window.addEventListener('keydown', onKey);
        window.addEventListener('smp-tv-overlay-close', onOverlayClose);
        const id = window.requestAnimationFrame(() => {
            document.querySelector<HTMLElement>('[data-tv-more-details-close="1"]')?.focus({ preventScroll: true });
        });
        return () => {
            window.cancelAnimationFrame(id);
            window.removeEventListener('keydown', onKey);
            window.removeEventListener('smp-tv-overlay-close', onOverlayClose);
        };
    }, [onClose]);

    const tagline = String(item.tagline || '').trim();
    const summary = String(item.summary || '').trim();

    return createPortal(
        <div
            className="fixed inset-0 z-[3600] flex items-center justify-center p-4"
            role="dialog"
            aria-modal="true"
            data-tv-select-menu="1"
            data-tv-more-details="1"
            {...portalShield}
            aria-label={t('mediaPlayerPage.moreDetails')}
        >
            <button
                type="button"
                tabIndex={-1}
                className="absolute inset-0 bg-black/70 backdrop-blur-md"
                aria-label={t('common.close')}
                onClick={onClose}
            />
            <div className="relative flex max-h-[85vh] w-full max-w-3xl flex-col gap-4 rounded-3xl border border-white/10 bg-[#15171c] p-6 shadow-2xl">
                <div className="flex items-start justify-between gap-4">
                    <h2 className="min-w-0 text-xl font-black text-white sm:text-2xl">{item.title}</h2>
                    <button
                        type="button"
                        data-tv-item="1"
                        data-tv-more-details-close="1"
                        aria-label={t('common.close')}
                        className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-white/10 text-white hover:bg-white/20"
                        onClick={onClose}
                    >
                        <X className="h-5 w-5" />
                    </button>
                </div>
                <div className="min-h-0 flex-1 overflow-y-auto custom-scrollbar" data-tv-overlay-scroll="1">
                    {tagline ? <p className="mb-3 text-base italic text-white/60">{tagline}</p> : null}
                    <p className="whitespace-pre-line text-base leading-relaxed text-white/85 sm:text-lg">
                        {summary || t('mediaPlayerPage.noDescription')}
                    </p>
                </div>
            </div>
        </div>,
        document.body,
    );
};
