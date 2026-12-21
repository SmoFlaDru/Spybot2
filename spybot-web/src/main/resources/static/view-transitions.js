// Directional slide for cross-document view transitions (see styles.css).
// Compares the nav position of the page we came from and the page we are
// revealing, and tags the transition so CSS can slide left or right.
// Browsers without cross-document view transition support never fire pagereveal.
window.addEventListener("pagereveal", (event) => {
    if (!event.viewTransition || !window.navigation || !navigation.activation) return;

    const fromUrl = navigation.activation.from && navigation.activation.from.url;
    if (!fromUrl) return;

    const paths = Array.from(document.querySelectorAll("#navbar-menu .navbar-nav .nav-link"))
        .map((link) => new URL(link.href, location.href).pathname);
    const fromIndex = paths.indexOf(new URL(fromUrl).pathname);
    const toIndex = paths.indexOf(location.pathname);
    if (fromIndex < 0 || toIndex < 0 || fromIndex === toIndex) return;

    event.viewTransition.types.add(toIndex > fromIndex ? "slide-forward" : "slide-back");
});

// The page-content snapshot is the whole (document-tall) wrapper, and the browser animates its group
// from the old geometry (shifted up by the scroll offset) to the new one, which made the outgoing page
// look like it scrolled to the top while sliding out. Just before the old snapshot is captured, pin the
// wrapper to a viewport-sized box showing the current scroll offset, so it only slides horizontally.
window.addEventListener("pageswap", (event) => {
    if (!event.viewTransition || !window.scrollY) return;
    const header = document.querySelector(".sticky-top");
    const root = document.documentElement;
    const wrapper = document.querySelector(".page-wrapper");
    if (!wrapper) return;
    // Clip below the sticky header, but shift the content by its exact on-screen position.
    const top = header ? header.getBoundingClientRect().bottom : 0;
    const shift = top - wrapper.getBoundingClientRect().top; // current on-screen offset of the content
    root.style.setProperty("--vt-top", top + "px");
    root.style.setProperty("--vt-scroll", -shift + "px");
    const scrollY = window.scrollY;
    root.classList.add("vt-freeze-old");
    // Undo if the navigation is aborted or the page is later restored from the back/forward cache.
    const unfreeze = () => {
        if (!root.classList.contains("vt-freeze-old")) return;
        root.classList.remove("vt-freeze-old");
        window.scrollTo(0, scrollY); // the collapsed layout clamped the scroll position
    };
    event.viewTransition.finished.then(unfreeze, unfreeze);
    window.addEventListener("pageshow", unfreeze, {once: true});
});
