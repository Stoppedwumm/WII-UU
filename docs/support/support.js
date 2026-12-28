// The light / dark choice, shared with the front page (remembered per browser). Loaded in the head, so the
// page never flashes in the other theme; the button is added once the top bar is there.
(() => {
  const root = document.documentElement;
  try { const t = localStorage.getItem("wiiuu-theme"); if (t) root.dataset.theme = t; } catch (e) {}
  addEventListener("DOMContentLoaded", () => {
    const b = document.createElement("button");
    b.id = "theme"; b.type = "button"; b.textContent = "◐";
    b.title = "Toggle dark mode"; b.setAttribute("aria-label", b.title);
    b.onclick = () => {
      const dark = root.dataset.theme ? root.dataset.theme === "dark" : matchMedia("(prefers-color-scheme: dark)").matches;
      root.dataset.theme = dark ? "light" : "dark";
      try { localStorage.setItem("wiiuu-theme", root.dataset.theme); } catch (e) {}
    };
    document.querySelector("header nav").appendChild(b);
  });
})();
