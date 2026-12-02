/** The "Did you know?" fact the widget is showing right now, for the native phone Title page (null while loading or empty). */
let current: { label: string; text: string } | null = null;

export const setNativeFact = (fact: { label: string; text: string } | null): void => {
    current = fact;
};

export const getNativeFact = (): { label: string; text: string } | null => current;
