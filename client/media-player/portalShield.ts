import type React from 'react';

const stop = (event: React.SyntheticEvent) => event.stopPropagation();

/**
 * A dialog opened from a poster's menu is portalled to <body>, but React still bubbles its events up the component
 * tree to the poster card that owns the menu. The card listens for pointer-down (its long-press opens the context
 * menu) and clicks (open the title), so touching the dialog started another menu or opened another title behind it.
 * Spread this on the dialog's root so none of those events leave it.
 */
export const portalShield = {
    onClick: stop,
    onPointerDown: stop,
    onPointerUp: stop,
    onPointerMove: stop,
    onPointerCancel: stop,
    onPointerEnter: stop,
    onPointerLeave: stop,
    onTouchStart: stop,
    onTouchEnd: stop,
    onMouseDown: stop,
    onContextMenu: (event: React.SyntheticEvent) => {
        event.stopPropagation();
    },
} as const;
