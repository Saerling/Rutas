/**
 * The same two calls as the phone's store, on the browser's own localStorage. SQLite's web version needs
 * SharedArrayBuffer, which browsers only give to isolated pages: without it the whole site stayed blank.
 * There is nothing saved on the server, and a browser that blocks storage just forgets.
 */
const Storage = {
  getItemSync(key: string): string | null {
    try {
      return typeof window === "undefined" ? null : window.localStorage.getItem(key);
    } catch {
      return null;
    }
  },
  setItemSync(key: string, value: string) {
    try {
      window.localStorage.setItem(key, value);
    } catch {
      // Private windows and full storage: the choice lasts until the page closes.
    }
  },
};

export default Storage;
