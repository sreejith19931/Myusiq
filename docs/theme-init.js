(function () {
  try {
    var saved = localStorage.getItem('myusiq-theme');
    if (saved === 'light' || saved === 'dark') {
      document.documentElement.setAttribute('data-theme', saved);
    }
  } catch (error) {
    /* Storage can be blocked; the OS preference still applies. */
  }
})();
