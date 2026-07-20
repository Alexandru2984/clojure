(() => {
  const KEY = "eventpulse-theme";
  const root = document.documentElement;
  let stored = null;
  try {
    stored = localStorage.getItem(KEY);
  } catch (_) {
    stored = null;
  }
  const fromUrl = new URLSearchParams(location.search).get("theme");
  const initial = fromUrl === "light" || fromUrl === "dark" ? fromUrl : stored;
  if (initial === "light" || initial === "dark") root.dataset.theme = initial;
  document.addEventListener("DOMContentLoaded", () => {
    const button = document.getElementById("themeToggle");
    if (!button) return;
    button.addEventListener("click", () => {
      const next = (root.dataset.theme || "dark") === "dark" ? "light" : "dark";
      root.dataset.theme = next;
      try {
        localStorage.setItem(KEY, next);
      } catch (_) {
        /* private mode: theme just won't persist */
      }
    });
  });
})();
