(function () {
  'use strict';

  var root = document.documentElement;
  var toggle = document.querySelector('.theme-toggle');
  var media = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

  function savedTheme() {
    try {
      var value = localStorage.getItem('myusiq-theme');
      return value === 'light' || value === 'dark' ? value : null;
    } catch (error) {
      return null;
    }
  }

  function currentTheme() {
    var attr = root.getAttribute('data-theme');
    if (attr === 'light' || attr === 'dark') {
      return attr;
    }
    return media && media.matches ? 'dark' : 'light';
  }

  function applyTheme(theme, persist) {
    root.setAttribute('data-theme', theme);
    if (persist) {
      try {
        localStorage.setItem('myusiq-theme', theme);
      } catch (error) {
        /* The choice still applies for this page view. */
      }
    }
    if (toggle) {
      var label = theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme';
      toggle.setAttribute('aria-label', label);
      toggle.setAttribute('title', label);
      toggle.setAttribute('aria-pressed', theme === 'dark' ? 'true' : 'false');
    }
    var color = theme === 'dark' ? '#0B0917' : '#FAF6EF';
    var metas = document.querySelectorAll('meta[name="theme-color"]');
    for (var i = 0; i < metas.length; i += 1) {
      metas[i].setAttribute('content', color);
    }
  }

  applyTheme(currentTheme(), false);

  if (toggle) {
    toggle.addEventListener('click', function () {
      applyTheme(currentTheme() === 'dark' ? 'light' : 'dark', true);
    });
  }

  if (media) {
    var onSystemChange = function () {
      if (!savedTheme()) {
        applyTheme(media.matches ? 'dark' : 'light', false);
      }
    };
    if (media.addEventListener) {
      media.addEventListener('change', onSystemChange);
    } else if (media.addListener) {
      media.addListener(onSystemChange);
    }
  }

  /* Mobile menu: native <details> works without JS; close it after a tap. */
  var menu = document.querySelector('.mobile-menu');
  if (menu) {
    var menuLinks = menu.querySelectorAll('a');
    for (var j = 0; j < menuLinks.length; j += 1) {
      menuLinks[j].addEventListener('click', function () {
        menu.removeAttribute('open');
      });
    }
    document.addEventListener('keydown', function (event) {
      if (event.key === 'Escape' && menu.hasAttribute('open')) {
        menu.removeAttribute('open');
        var summary = menu.querySelector('summary');
        if (summary) {
          summary.focus();
        }
      }
    });
  }

  /* Screenshot lightbox: native <dialog> traps focus and closes on Escape. */
  var dialog = document.querySelector('dialog.lightbox');
  if (dialog && typeof dialog.showModal === 'function') {
    var dialogImage = dialog.querySelector('img');
    var dialogCaption = dialog.querySelector('.lightbox-caption');
    var closeButton = dialog.querySelector('.lightbox-close');
    var lastTrigger = null;
    var triggers = document.querySelectorAll('[data-lightbox]');

    var openLightbox = function (trigger) {
      var image = trigger.querySelector('img');
      var full = trigger.getAttribute('data-full') || (image ? image.getAttribute('src') : '');
      var caption = trigger.getAttribute('data-caption') || (image ? image.getAttribute('alt') : '');
      if (!full || !dialogImage) {
        return;
      }
      lastTrigger = trigger;
      dialogImage.setAttribute('src', full);
      dialogImage.setAttribute('alt', caption);
      if (dialogCaption) {
        dialogCaption.textContent = caption;
      }
      dialog.showModal();
    };

    for (var k = 0; k < triggers.length; k += 1) {
      triggers[k].addEventListener('click', function (event) {
        event.preventDefault();
        openLightbox(this);
      });
    }

    if (closeButton) {
      closeButton.addEventListener('click', function () {
        dialog.close();
      });
    }

    dialog.addEventListener('click', function (event) {
      if (event.target === dialog) {
        dialog.close();
      }
    });

    dialog.addEventListener('close', function () {
      if (lastTrigger) {
        lastTrigger.focus();
        lastTrigger = null;
      }
    });
  }
})();
