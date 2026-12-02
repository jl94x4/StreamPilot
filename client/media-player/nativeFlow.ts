/**
 * Stage 3i of the web-free Title page: block positions without the web page's layout. The native page used to place
 * every block at the top / height the web page measured; flow mode gives each block a fixed gap after the previous one
 * and lets it size to its content (height 0 = wrap content on the Java side). `flowify` rewrites a payload that way.
 * Gaps come from the captured web layouts (movie, show, season, episode pages).
 */
type Block = Record<string, any>;

const GAP = {
    afterDirected: 12.8,
    dykToKv: 16.8,
    dykToHead: 14.5,
    kvToHead: 36,
    headToRail: 8,
    headToEps: 8,
    railToHead: 32,
    lineToHead: 24,
};

export const nativeFlowEnabled = (): boolean => {
    try {
        return localStorage.getItem('smpNativeFlow') !== '0';
    } catch {
        return true;
    }
};

/** On by default; localStorage smpNativeData=0 turns it off (back to the scrape). Send the payload built from item data (nativeBuild) instead of the scrape when the geometry profile allows. */
export const nativeDataEnabled = (): boolean => {
    try {
        return localStorage.getItem('smpNativeData') !== '0';
    } catch {
        return true;
    }
};

export const flowify = (page: Record<string, any>): Record<string, any> => {
    const blocks: Block[] = Array.isArray(page.blocks) ? page.blocks : [];
    const out: Block[] = [];
    let cursor = 0;
    let prevKind = 'directed';
    const place = (kind: string, gap: number, h: number): number => {
        cursor += gap;
        const top = cursor;
        cursor += h;
        prevKind = kind;
        return top;
    };
    for (const b of blocks) {
        if (b.k === 'dyk') {
            out.push({ ...b, top: place('dyk', GAP.afterDirected, 0), h: 0, minH: 84 });
        } else if (b.k === 'kv') {
            out.push({ ...b, top: place('kv', prevKind === 'dyk' ? GAP.dykToKv : GAP.afterDirected, 0), h: 0 });
        } else if (b.k === 'epshead') {
            const gap = prevKind === 'dyk' ? GAP.dykToHead : prevKind === 'kv' ? GAP.kvToHead : GAP.afterDirected;
            out.push({ ...b, top: place('head', gap, b.h || 24), h: b.h || 24 });
        } else if (b.k === 'eps') {
            out.push({ ...b, top: place('eps', GAP.headToEps, 0), h: 0, rows: (b.rows || []).map((r: Block) => ({ ...r, top: 0, h: 0 })) });
        } else if (b.k === 'line') {
            out.push({ ...b, top: place('line', GAP.railToHead, 1), h: 1 });
        } else if (b.k === 'rail') {
            const head = b.header ? { ...b.header } : null;
            if (head) {
                const gap = prevKind === 'dyk' ? GAP.dykToHead : prevKind === 'kv' ? GAP.kvToHead : prevKind === 'line' ? GAP.lineToHead : prevKind === 'rail' ? GAP.railToHead : GAP.afterDirected;
                head.top = place('head', gap, head.h || 24);
            }
            const first = (b.items || [])[0] || {};
            // The web rail was taller than its content (caption room): keep that much space under it.
            const tail = first.round ? 0 : (first.w || 0) > 200 ? 7 : 13;
            out.push({ ...b, header: head, top: place('rail', head ? GAP.headToRail : GAP.afterDirected, 0), h: 0 });
            cursor += tail;
        } else {
            out.push(b);
        }
    }
    return { ...page, directedBottom: 0, blocks: out };
};
