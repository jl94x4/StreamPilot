// Custom home modules inside the main dashboard grid (upstream feature request
// jl94x4/StreamPilot#229). A module either keeps its own full-width row
// (`section`, the default and upstream behaviour) or sits in the main grid's
// left (1/3) or right (2/3) column, above or below the built-in widgets.
// Shared by the server (module normalization) and the client (layout, editor).

export const HOME_MODULE_PLACEMENTS = ['section', 'left-top', 'left-bottom', 'right-top', 'right-bottom'];

export const HOME_MODULE_PLACEMENT_OPTIONS = [
    { value: 'section', label: 'Own row (full width)' },
    { value: 'left-top', label: 'Main grid: left column, top' },
    { value: 'left-bottom', label: 'Main grid: left column, bottom' },
    { value: 'right-top', label: 'Main grid: right column, top' },
    { value: 'right-bottom', label: 'Main grid: right column, bottom' },
];

export const normalizeHomeModulePlacement = (value) => {
    const placement = String(value || '').trim();
    return HOME_MODULE_PLACEMENTS.includes(placement) ? placement : 'section';
};

export const isMainGridPlacement = (value) => normalizeHomeModulePlacement(value) !== 'section';

/**
 * Group the modules shown in the main grid by column and position.
 * `modules` must already be the ones this viewer may see; modules whose
 * section is hidden in the Home Layout stay hidden here too.
 */
export const groupMainGridModules = (modules = [], hiddenSections = []) => {
    const hidden = new Set(Array.isArray(hiddenSections) ? hiddenSections : []);
    const groups = { 'left-top': [], 'left-bottom': [], 'right-top': [], 'right-bottom': [] };
    for (const module of Array.isArray(modules) ? modules : []) {
        if (!module || hidden.has(`customModule:${module.id}`)) continue;
        const placement = normalizeHomeModulePlacement(module.placement);
        if (placement !== 'section') groups[placement].push(module);
    }
    return groups;
};
