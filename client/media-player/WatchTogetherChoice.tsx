import React, { useEffect } from 'react';
import { LogIn, Users, X } from 'lucide-react';
import { createPortal } from 'react-dom';
import { useDiscoverI18n } from './host';
import { useNativeDialog } from '../plex-client/useNativeDialog';
import type { PlayerItem } from './types';

/** What the Watch Together button asks first: start a party for this title, or join a friend's. */
export const WatchTogetherChoice: React.FC<{
    item: PlayerItem;
    onHost: () => void;
    onJoin: () => void;
    onClose: () => void;
}> = ({ item, onHost, onJoin, onClose }) => {
    const { t } = useDiscoverI18n();

    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };
        const onOverlayClose = () => onClose();
        window.addEventListener('keydown', onKey);
        window.addEventListener('smp-tv-overlay-close', onOverlayClose);
        const id = window.requestAnimationFrame(() => {
            document.querySelector<HTMLElement>('[data-tv-wt-choice-host="1"]')?.focus({ preventScroll: true });
        });
        return () => {
            window.cancelAnimationFrame(id);
            window.removeEventListener('keydown', onKey);
            window.removeEventListener('smp-tv-overlay-close', onOverlayClose);
        };
    }, [onClose]);

    const rowClass = 'flex w-full items-center gap-4 rounded-2xl border border-white/10 bg-white/5 px-5 py-4 text-left text-white transition-colors hover:bg-white/10';

    const native = useNativeDialog(
        {
            title: t('mediaPlayerPage.watchTogether'),
            subtitle: item.title,
            focus: 'host',
            buttons: [
                { k: 'host', l: t('mediaPlayerPage.watchTogetherHostParty'), d: t('mediaPlayerPage.watchTogetherHostPartyHint') },
                { k: 'join', l: t('mediaPlayerPage.watchTogetherJoinParty'), d: t('mediaPlayerPage.watchTogetherJoinPartyHint') },
                { k: 'back', l: t('common.close') },
            ],
        },
        (key) => {
            if (key === 'host') onHost();
            else if (key === 'join') onJoin();
            else onClose();
        },
    );

    return createPortal(
        <div
            className={`fixed inset-0 z-[3600] flex items-center justify-center p-4${native ? ' invisible' : ''}`}
            role="dialog"
            aria-modal="true"
            data-tv-select-menu="1"
            data-tv-wt-choice="1"
            aria-label={t('mediaPlayerPage.watchTogether')}
        >
            <button
                type="button"
                tabIndex={-1}
                className="absolute inset-0 bg-black/70 backdrop-blur-md"
                aria-label={t('common.close')}
                onClick={onClose}
            />
            <div className="relative flex w-full max-w-xl flex-col gap-3 rounded-3xl border border-white/10 bg-[#15171c] p-6 shadow-2xl">
                <div className="flex items-start justify-between gap-4">
                    <div className="min-w-0">
                        <h2 className="text-xl font-black text-white sm:text-2xl">{t('mediaPlayerPage.watchTogether')}</h2>
                        <p className="mt-1 truncate text-sm text-white/60">{item.title}</p>
                    </div>
                    <button
                        type="button"
                        tabIndex={-1}
                        aria-label={t('common.close')}
                        className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-white/10 text-white hover:bg-white/20"
                        onClick={onClose}
                    >
                        <X className="h-5 w-5" />
                    </button>
                </div>
                <button
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    data-tv-wt-choice-host="1"
                    className={rowClass}
                    onClick={onHost}
                >
                    <Users className="h-6 w-6 shrink-0" />
                    <span className="min-w-0">
                        <span className="block text-lg font-bold">{t('mediaPlayerPage.watchTogetherHostParty')}</span>
                        <span className="block text-sm text-white/60">{t('mediaPlayerPage.watchTogetherHostPartyHint')}</span>
                    </span>
                </button>
                <button
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={rowClass}
                    onClick={onJoin}
                >
                    <LogIn className="h-6 w-6 shrink-0" />
                    <span className="min-w-0">
                        <span className="block text-lg font-bold">{t('mediaPlayerPage.watchTogetherJoinParty')}</span>
                        <span className="block text-sm text-white/60">{t('mediaPlayerPage.watchTogetherJoinPartyHint')}</span>
                    </span>
                </button>
            </div>
        </div>,
        document.body,
    );
};
