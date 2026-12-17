(function () {
  'use strict';

  var root = document.documentElement;
  var toggle = document.querySelector('.theme-toggle');
  var media = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;
  var motionQuery = window.matchMedia ? window.matchMedia('(prefers-reduced-motion: reduce)') : null;
  var fineHover = window.matchMedia ? window.matchMedia('(hover: hover) and (pointer: fine)') : null;

  function prefersReducedMotion() {
    return !!(motionQuery && motionQuery.matches);
  }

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

  /* Hero phone tilt: a slow tilt that follows a mouse or stylus. Touch does not tilt. */
  var phoneCard = document.querySelector('.phonecard');
  if (phoneCard) {
    var stage = phoneCard.querySelector('.stage');
    var tiltFrame = 0;
    var tiltX = 0;
    var tiltY = 0;

    var applyTilt = function () {
      tiltFrame = 0;
      if (!stage) {
        return;
      }
      stage.style.setProperty('--tilt-x', tiltX.toFixed(2) + 'deg');
      stage.style.setProperty('--tilt-y', tiltY.toFixed(2) + 'deg');
    };

    var queueTilt = function (x, y) {
      tiltX = x;
      tiltY = y;
      if (!tiltFrame) {
        tiltFrame = window.requestAnimationFrame(applyTilt);
      }
    };

    var resetTilt = function () {
      phoneCard.classList.remove('is-tilting');
      queueTilt(0, 0);
    };

    if (stage) {
      phoneCard.addEventListener('pointermove', function (event) {
        if (prefersReducedMotion() || event.pointerType === 'touch') {
          return;
        }
        if (fineHover && !fineHover.matches) {
          return;
        }
        var rect = phoneCard.getBoundingClientRect();
        if (!rect.width || !rect.height) {
          return;
        }
        var px = Math.max(-0.5, Math.min(0.5, (event.clientX - rect.left) / rect.width - 0.5));
        var py = Math.max(-0.5, Math.min(0.5, (event.clientY - rect.top) / rect.height - 0.5));
        phoneCard.classList.add('is-tilting');
        queueTilt(-py * 5, px * 8);
      });

      phoneCard.addEventListener('pointerleave', resetTilt);
      phoneCard.addEventListener('pointercancel', resetTilt);
      window.addEventListener('blur', resetTilt);
    }
  }

  /* Bento cards: pointer-follow glow and a small inner parallax. */
  var bentoCards = document.querySelectorAll('.bento .card');
  Array.prototype.forEach.call(bentoCards, function (card) {
    var glowFrame = 0;
    var glowX = 0;
    var glowY = 0;

    var applyGlow = function () {
      glowFrame = 0;
      var rect = card.getBoundingClientRect();
      if (!rect.width || !rect.height) {
        return;
      }
      var nx = Math.max(-0.5, Math.min(0.5, (glowX - rect.left) / rect.width - 0.5));
      var ny = Math.max(-0.5, Math.min(0.5, (glowY - rect.top) / rect.height - 0.5));
      card.style.setProperty('--gx', (nx * 2).toFixed(3));
      card.style.setProperty('--gy', (ny * 2).toFixed(3));
      card.style.setProperty('--glow-x', (nx * 90).toFixed(1) + 'px');
      card.style.setProperty('--glow-y', (ny * 70).toFixed(1) + 'px');
    };

    var resetGlow = function () {
      if (glowFrame) {
        window.cancelAnimationFrame(glowFrame);
        glowFrame = 0;
      }
      card.style.setProperty('--gx', '0');
      card.style.setProperty('--gy', '0');
      card.style.setProperty('--glow-x', '0px');
      card.style.setProperty('--glow-y', '0px');
    };

    card.addEventListener('pointermove', function (event) {
      if (prefersReducedMotion() || event.pointerType === 'touch') {
        return;
      }
      if (fineHover && !fineHover.matches) {
        return;
      }
      glowX = event.clientX;
      glowY = event.clientY;
      if (!glowFrame) {
        glowFrame = window.requestAnimationFrame(applyGlow);
      }
    });
    card.addEventListener('pointerleave', resetGlow);
    card.addEventListener('pointercancel', resetGlow);
  });

  /* Tabs: feature groups and format groups. All panels stay in the document. */
  function initTabs(group) {
    var tabs = Array.prototype.slice.call(group.querySelectorAll('[role="tab"]'));
    if (!tabs.length) {
      return;
    }
    var panels = tabs.map(function (tab) {
      return document.getElementById(tab.getAttribute('aria-controls'));
    });
    for (var p = 0; p < panels.length; p += 1) {
      if (!panels[p]) {
        return;
      }
    }

    group.classList.add('tabs-ready');
    var activeIndex = 0;
    for (var a = 0; a < tabs.length; a += 1) {
      if (tabs[a].getAttribute('aria-selected') === 'true') {
        activeIndex = a;
      }
    }

    var activate = function (index, shouldFocus) {
      activeIndex = (index + tabs.length) % tabs.length;
      for (var i = 0; i < tabs.length; i += 1) {
        var selected = i === activeIndex;
        tabs[i].setAttribute('aria-selected', selected ? 'true' : 'false');
        tabs[i].setAttribute('tabindex', selected ? '0' : '-1');
        panels[i].classList.toggle('is-active', selected);
        if (selected) {
          panels[i].removeAttribute('aria-hidden');
          panels[i].removeAttribute('inert');
        } else {
          panels[i].setAttribute('aria-hidden', 'true');
          panels[i].setAttribute('inert', '');
        }
      }
      if (shouldFocus) {
        tabs[activeIndex].focus();
      }
    };

    tabs.forEach(function (tab, index) {
      tab.addEventListener('click', function () {
        activate(index, false);
      });
      tab.addEventListener('keydown', function (event) {
        var next = null;
        if (event.key === 'ArrowRight' || event.key === 'ArrowDown') {
          next = activeIndex + 1;
        } else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') {
          next = activeIndex - 1;
        } else if (event.key === 'Home') {
          next = 0;
        } else if (event.key === 'End') {
          next = tabs.length - 1;
        }
        if (next !== null) {
          event.preventDefault();
          activate(next, true);
        }
      });
    });

    activate(activeIndex, false);
  }

  var tabGroups = document.querySelectorAll('[data-tabs]');
  for (var t = 0; t < tabGroups.length; t += 1) {
    initTabs(tabGroups[t]);
  }

  /* Sound preview: play/pause drives the EQ bars, lyric line and vinyl. */
  var hero = document.querySelector('.hero');
  var soundCard = document.querySelector('.sound-card');
  if (soundCard) {
    var eqbars = soundCard.querySelector('.eqbars');
    var eqToggle = soundCard.querySelector('.eq-toggle');
    var eqTimer = null;
    var previewPaused = false;

    var syncPreview = function () {
      if (hero) {
        hero.classList.toggle('is-paused', previewPaused);
      }
      if (eqToggle) {
        var label = previewPaused ? 'Play sound preview' : 'Pause sound preview';
        eqToggle.setAttribute('aria-label', label);
        eqToggle.setAttribute('title', label);
      }
    };

    if (eqToggle) {
      eqToggle.addEventListener('click', function () {
        previewPaused = !previewPaused;
        syncPreview();
      });
    }
    syncPreview();

    if (eqbars) {
      soundCard.addEventListener('pointerdown', function (event) {
        if (prefersReducedMotion() || event.pointerType !== 'touch') {
          return;
        }
        eqbars.classList.add('is-live');
        if (eqTimer) {
          window.clearTimeout(eqTimer);
        }
        eqTimer = window.setTimeout(function () {
          eqbars.classList.remove('is-live');
          eqTimer = null;
        }, 1800);
      });

      /* On desktop, the bars lean toward the pointer with a small per-bar gain. */
      var eqBarEls = eqbars.querySelectorAll('i');
      var eqFrame = 0;
      var eqPointX = 0;
      var eqPointY = 0;

      var resetEqGain = function () {
        if (eqFrame) {
          window.cancelAnimationFrame(eqFrame);
          eqFrame = 0;
        }
        for (var b = 0; b < eqBarEls.length; b += 1) {
          eqBarEls[b].style.removeProperty('--eq-gain');
        }
      };

      var applyEqGain = function () {
        eqFrame = 0;
        var eqRect = eqbars.getBoundingClientRect();
        if (!eqRect.width || !eqRect.height) {
          return;
        }
        var yLevel = Math.max(0, Math.min(1, (eqPointY - eqRect.top) / eqRect.height));
        for (var b = 0; b < eqBarEls.length; b += 1) {
          var barRect = eqBarEls[b].getBoundingClientRect();
          var center = barRect.left + barRect.width / 2;
          var near = Math.max(0, 1 - Math.abs(eqPointX - center) / 70);
          var gain = Math.min(1, 0.58 + 0.25 * yLevel + 0.17 * near);
          eqBarEls[b].style.setProperty('--eq-gain', gain.toFixed(3));
        }
      };

      soundCard.addEventListener('pointermove', function (event) {
        if (prefersReducedMotion() || event.pointerType === 'touch') {
          return;
        }
        if (fineHover && !fineHover.matches) {
          return;
        }
        eqPointX = event.clientX;
        eqPointY = event.clientY;
        if (!eqFrame) {
          eqFrame = window.requestAnimationFrame(applyEqGain);
        }
      });
      soundCard.addEventListener('pointerleave', resetEqGain);
      soundCard.addEventListener('pointercancel', resetEqGain);
    }
  }

  /* Highlight ticker: a slow, pausable marquee on wide screens only. */
  var strip = document.querySelector('.strip');
  var stripViewport = strip ? strip.querySelector('.strip-viewport') : null;
  var stripTrack = strip ? strip.querySelector('.strip-track') : null;
  var stripToggle = strip ? strip.querySelector('.strip-toggle') : null;
  if (strip && stripViewport && stripTrack) {
    var wideQuery = window.matchMedia ? window.matchMedia('(min-width: 901px)') : null;
    var stripClone = null;
    var stripPaused = false;

    var syncStrip = function () {
      var label = stripPaused ? 'Play highlights ticker' : 'Pause highlights ticker';
      strip.classList.toggle('is-paused', stripPaused);
      if (stripToggle) {
        stripToggle.setAttribute('aria-label', label);
        stripToggle.setAttribute('title', label);
      }
    };

    var updateStrip = function () {
      var active = !prefersReducedMotion() && (!wideQuery || wideQuery.matches);
      if (active && !stripClone) {
        stripClone = stripTrack.cloneNode(true);
        stripClone.classList.add('is-clone');
        stripClone.removeAttribute('role');
        stripClone.setAttribute('aria-hidden', 'true');
        stripViewport.appendChild(stripClone);
      } else if (!active && stripClone) {
        stripClone.parentNode.removeChild(stripClone);
        stripClone = null;
      }
      strip.classList.toggle('strip-marquee', active);
      if (stripToggle) {
        if (active) {
          stripToggle.removeAttribute('hidden');
        } else {
          stripToggle.setAttribute('hidden', '');
        }
      }
      syncStrip();
    };

    if (stripToggle) {
      stripToggle.addEventListener('click', function () {
        stripPaused = !stripPaused;
        syncStrip();
      });
    }

    if ('IntersectionObserver' in window) {
      var stripObserver = new IntersectionObserver(function (entries) {
        entries.forEach(function (entry) {
          strip.classList.toggle('is-offscreen', !entry.isIntersecting);
        });
      }, { threshold: 0.05 });
      stripObserver.observe(strip);
    }

    updateStrip();
    if (motionQuery) {
      if (motionQuery.addEventListener) {
        motionQuery.addEventListener('change', updateStrip);
      } else if (motionQuery.addListener) {
        motionQuery.addListener(updateStrip);
      }
    }
    if (wideQuery) {
      if (wideQuery.addEventListener) {
        wideQuery.addEventListener('change', updateStrip);
      } else if (wideQuery.addListener) {
        wideQuery.addListener(updateStrip);
      }
    }
  }

  /* Copy the APK SHA-256 value. */
  var copyStatus = document.getElementById('copy-status');

  function fallbackCopy(text) {
    var active = document.activeElement;
    var area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', '');
    area.className = 'clipboard-fallback';
    document.body.appendChild(area);
    area.select();
    var ok = false;
    try {
      ok = document.execCommand('copy');
    } catch (error) {
      ok = false;
    }
    document.body.removeChild(area);
    if (active && typeof active.focus === 'function') {
      active.focus();
    }
    return ok;
  }

  function copyText(text) {
    if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
      try {
        return navigator.clipboard.writeText(text).then(function () {
          return true;
        }, function () {
          return fallbackCopy(text);
        });
      } catch (error) {
        return Promise.resolve(fallbackCopy(text));
      }
    }
    return Promise.resolve(fallbackCopy(text));
  }

  var copyButtons = document.querySelectorAll('.copy-btn[data-copy-target]');
  Array.prototype.forEach.call(copyButtons, function (button) {
    var timer = null;
    button.addEventListener('click', function () {
      var target = document.getElementById(button.getAttribute('data-copy-target'));
      if (!target) {
        return;
      }
      var text = target.textContent.replace(/\s+/g, '');
      var label = button.querySelector('.copy-text');
      copyText(text).then(function (ok) {
        if (ok) {
          button.classList.add('is-copied');
          if (label) {
            label.textContent = 'Copied';
          }
          if (copyStatus) {
            copyStatus.textContent = (button.getAttribute('data-copy-name') || 'SHA-256') + ' copied.';
          }
          if (timer) {
            window.clearTimeout(timer);
          }
          timer = window.setTimeout(function () {
            button.classList.remove('is-copied');
            if (label) {
              label.textContent = 'Copy';
            }
            timer = null;
          }, 1900);
        } else if (copyStatus) {
          copyStatus.textContent = 'Copy failed. Select the SHA-256 and copy it manually.';
        }
      });
    });
  });

  /* FAQ accordion: one answer open at a time, animated when motion is allowed. */
  var faqItems = Array.prototype.slice.call(document.querySelectorAll('.faq-item'));
  if (faqItems.length) {
    var closeFaq = function (item, immediate) {
      if (!item.open || item._faqClosing) {
        return;
      }
      var answer = item.querySelector('.faq-answer');
      if (!answer) {
        item.open = false;
        return;
      }
      var fromHeight = answer.getBoundingClientRect().height;
      if (item._faqAnim) {
        item._faqAnim.cancel();
        item._faqAnim = null;
      }
      if (immediate || prefersReducedMotion() || typeof answer.animate !== 'function' || !fromHeight) {
        item.open = false;
        return;
      }
      item._faqClosing = true;
      var closing = answer.animate(
        [
          { height: fromHeight + 'px', opacity: 1 },
          { height: '0px', opacity: 0.35 }
        ],
        { duration: 200, easing: 'cubic-bezier(0.4, 0, 0.7, 0.2)', fill: 'forwards' }
      );
      item._faqAnim = closing;
      closing.onfinish = function () {
        item.open = false;
        item._faqClosing = false;
        if (item._faqAnim === closing) {
          item._faqAnim = null;
        }
        closing.cancel();
      };
      closing.oncancel = function () {
        item._faqClosing = false;
        if (item._faqAnim === closing) {
          item._faqAnim = null;
        }
      };
    };

    var openFaq = function (item) {
      if (item.open && !item._faqClosing) {
        return;
      }
      item._faqClosing = false;
      item.open = true;
      var answer = item.querySelector('.faq-answer');
      if (!answer || prefersReducedMotion() || typeof answer.animate !== 'function') {
        return;
      }
      var height = answer.scrollHeight;
      if (!height) {
        return;
      }
      var opening = answer.animate(
        [
          { height: '0px', opacity: 0.35 },
          { height: height + 'px', opacity: 1 }
        ],
        { duration: 280, easing: 'cubic-bezier(0.2, 0.7, 0.3, 1)' }
      );
      item._faqAnim = opening;
      opening.onfinish = function () {
        if (item._faqAnim === opening) {
          item._faqAnim = null;
        }
      };
      opening.oncancel = function () {
        if (item._faqAnim === opening) {
          item._faqAnim = null;
        }
      };
    };

    faqItems.forEach(function (item) {
      var summary = item.querySelector('summary');
      if (!summary) {
        return;
      }
      summary.addEventListener('click', function (event) {
        event.preventDefault();
        if (item.open) {
          if (!item._faqClosing) {
            closeFaq(item, false);
          }
          return;
        }
        faqItems.forEach(function (other) {
          if (other !== item && other.open) {
            closeFaq(other, true);
          }
        });
        openFaq(item);
      });
    });
  }

  /* Screenshot lightbox: arrows, keyboard, swipe, counter and focus return. */
  var dialog = document.querySelector('dialog.lightbox');
  if (dialog && typeof dialog.showModal === 'function') {
    var dialogImage = dialog.querySelector('#lightbox-img');
    var dialogCaption = dialog.querySelector('#lightbox-caption');
    var dialogCount = dialog.querySelector('.lightbox-count');
    var closeButton = dialog.querySelector('.lightbox-close');
    var prevButton = dialog.querySelector('.lightbox-nav.prev');
    var nextButton = dialog.querySelector('.lightbox-nav.next');
    var swipeStage = dialog.querySelector('.lightbox-stage');
    var triggers = Array.prototype.slice.call(document.querySelectorAll('[data-lightbox]'));
    var shots = [];

    triggers.forEach(function (trigger) {
      var image = trigger.querySelector('img');
      var full = trigger.getAttribute('data-full') || (image ? image.getAttribute('src') : '');
      if (!full) {
        return;
      }
      shots.push({
        full: full,
        caption: trigger.getAttribute('data-caption') || (image ? image.getAttribute('alt') : ''),
        trigger: trigger
      });
    });

    if (shots.length && dialogImage) {
      var shotIndex = 0;
      var lastTrigger = null;
      var preloaded = {};

      var preloadShot = function (index) {
        var shot = shots[(index + shots.length) % shots.length];
        if (!shot || preloaded[shot.full]) {
          return;
        }
        preloaded[shot.full] = true;
        var preload = new Image();
        preload.src = shot.full;
      };

      var showShot = function (index) {
        shotIndex = (index + shots.length) % shots.length;
        var shot = shots[shotIndex];
        dialogImage.setAttribute('src', shot.full);
        dialogImage.setAttribute('alt', shot.caption);
        if (dialogCaption) {
          dialogCaption.textContent = shot.caption;
        }
        if (dialogCount) {
          dialogCount.textContent = (shotIndex + 1) + ' / ' + shots.length;
        }
        preloadShot(shotIndex + 1);
        preloadShot(shotIndex - 1);
      };

      var openLightbox = function (trigger) {
        var index = -1;
        for (var n = 0; n < shots.length; n += 1) {
          if (shots[n].trigger === trigger) {
            index = n;
            break;
          }
        }
        if (index < 0) {
          return;
        }
        lastTrigger = trigger;
        showShot(index);
        dialog.showModal();
      };

      shots.forEach(function (shot) {
        shot.trigger.setAttribute('aria-haspopup', 'dialog');
        shot.trigger.addEventListener('click', function (event) {
          event.preventDefault();
          openLightbox(shot.trigger);
        });
      });

      if (prevButton) {
        prevButton.addEventListener('click', function () {
          showShot(shotIndex - 1);
        });
      }

      if (nextButton) {
        nextButton.addEventListener('click', function () {
          showShot(shotIndex + 1);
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

      dialog.addEventListener('keydown', function (event) {
        if (event.key === 'ArrowLeft') {
          event.preventDefault();
          showShot(shotIndex - 1);
        } else if (event.key === 'ArrowRight') {
          event.preventDefault();
          showShot(shotIndex + 1);
        }
      });

      if (swipeStage) {
        var swipePointerId = null;
        var swipeStartX = 0;
        var swipeStartY = 0;

        swipeStage.addEventListener('pointerdown', function (event) {
          if (event.pointerType === 'mouse' && event.button !== 0) {
            return;
          }
          if (event.target && event.target.closest && event.target.closest('button')) {
            return;
          }
          swipePointerId = event.pointerId;
          swipeStartX = event.clientX;
          swipeStartY = event.clientY;
          if (typeof swipeStage.setPointerCapture === 'function') {
            try {
              swipeStage.setPointerCapture(event.pointerId);
            } catch (error) {
              /* Capture is optional; the gesture still works inside the stage. */
            }
          }
        });

        var endSwipe = function (event) {
          if (event.pointerId !== swipePointerId) {
            return;
          }
          var dx = event.clientX - swipeStartX;
          var dy = event.clientY - swipeStartY;
          swipePointerId = null;
          if (Math.abs(dx) >= 40 && Math.abs(dx) > Math.abs(dy) * 1.25) {
            showShot(shotIndex + (dx < 0 ? 1 : -1));
          }
        };

        swipeStage.addEventListener('pointerup', endSwipe);
        swipeStage.addEventListener('pointercancel', function (event) {
          if (event.pointerId === swipePointerId) {
            swipePointerId = null;
          }
        });
        swipeStage.addEventListener('lostpointercapture', function (event) {
          if (event.pointerId === swipePointerId) {
            swipePointerId = null;
          }
        });
      }

      dialog.addEventListener('close', function () {
        if (lastTrigger) {
          lastTrigger.focus();
          lastTrigger = null;
        }
      });
    }
  }

  /* Active nav link follows the section in view. */
  function initScrollNav() {
    if (!document.body.classList.contains('home')) {
      return;
    }
    var navLinks = Array.prototype.slice.call(document.querySelectorAll('.nav-links a[href^="#"]'));
    var targets = [];
    navLinks.forEach(function (link) {
      var section = document.getElementById(link.getAttribute('href').slice(1));
      if (section) {
        targets.push({ id: section.id, link: link, section: section });
      }
    });
    if (!targets.length) {
      return;
    }

    var currentId = null;
    var ticking = false;

    var update = function () {
      ticking = false;
      var marker = window.pageYOffset + Math.min(window.innerHeight * 0.35, 180);
      var active = targets[0];
      for (var i = 0; i < targets.length; i += 1) {
        if (targets[i].section.getBoundingClientRect().top + window.pageYOffset <= marker) {
          active = targets[i];
        }
      }
      if (window.innerHeight + window.pageYOffset >= document.documentElement.scrollHeight - 4) {
        active = targets[targets.length - 1];
      }
      if (active.id !== currentId) {
        currentId = active.id;
        targets.forEach(function (target) {
          if (target === active) {
            target.link.setAttribute('aria-current', 'page');
          } else {
            target.link.removeAttribute('aria-current');
          }
        });
      }
    };

    var requestUpdate = function () {
      if (!ticking) {
        ticking = true;
        window.requestAnimationFrame(update);
      }
    };

    window.addEventListener('scroll', requestUpdate, { passive: true });
    window.addEventListener('resize', requestUpdate);
    window.addEventListener('hashchange', requestUpdate);
    update();
  }

  initScrollNav();

  /* Scroll reveal: only below-fold items are hidden first, and only once. */
  function initReveal() {
    if (!('IntersectionObserver' in window) || typeof Element.prototype.animate !== 'function' || prefersReducedMotion()) {
      return;
    }
    var seen = [];
    var items = [];
    var add = function (selector, stagger) {
      var list = document.querySelectorAll(selector);
      for (var i = 0; i < list.length; i += 1) {
        if (seen.indexOf(list[i]) !== -1) {
          continue;
        }
        seen.push(list[i]);
        items.push({
          el: list[i],
          delay: stagger ? Math.min(i % 4, 3) * 58 : 0
        });
      }
    };

    add('.strip', false);
    add('.section-head', false);
    add('.feature-tabs', false);
    add('.shot-card', true);
    add('.info-card', true);
    add('.privacy-note', false);
    add('.dl-card', true);
    add('.verify-card', false);
    add('.faq-item', true);
    add('.prose-card', false);
    add('.release', true);

    var viewport = window.innerHeight || document.documentElement.clientHeight;
    var pending = new Map();
    root.classList.add('js-reveal');
    items.forEach(function (item) {
      if (item.el.getBoundingClientRect().top < viewport * 0.94) {
        return;
      }
      item.el.classList.add('reveal-pending');
      pending.set(item.el, item.delay);
    });
    if (!pending.size) {
      return;
    }

    var observer = new IntersectionObserver(function (entries) {
      entries.forEach(function (entry) {
        if (!entry.isIntersecting) {
          return;
        }
        observer.unobserve(entry.target);
        var delay = pending.get(entry.target) || 0;
        pending.delete(entry.target);
        entry.target.classList.remove('reveal-pending');
        if (prefersReducedMotion()) {
          return;
        }
        var animation = entry.target.animate(
          [
            { opacity: 0, transform: 'translateY(14px)' },
            { opacity: 1, transform: 'translateY(0px)' }
          ],
          { duration: 520, delay: delay, easing: 'cubic-bezier(0.2, 0.7, 0.3, 1)', fill: 'backwards' }
        );
        if (animation.finished && animation.finished.catch) {
          animation.finished.catch(function () {
            /* A cancelled reveal leaves the element in its normal state. */
          });
        }
      });
    }, { rootMargin: '0px 0px -7% 0px', threshold: 0.06 });

    pending.forEach(function (delay, el) {
      observer.observe(el);
    });
  }

  initReveal();
})();
