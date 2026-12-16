(function () {
  'use strict';

  var form = document.getElementById('report-form');
  if (!form) {
    return;
  }

  var ISSUE_URL = 'https://github.com/sreejith19931/Myusiq/issues/new';
  var LABELS = 'bug';

  function value(id) {
    var el = document.getElementById(id);
    return el ? el.value.trim() : '';
  }

  function fence(text) {
    /* A log can hold backticks; do not let them close the code block. */
    return text.replace(/```/g, "'''");
  }

  function buildTitle() {
    var happened = value('whatHappened').split('\n')[0].trim();
    var short = happened.length > 70 ? happened.slice(0, 69).trim() + '…' : happened;
    return short ? '[Bug] ' + short : '[Bug] Myusiq bug report';
  }

  function buildBody() {
    var lines = [];
    lines.push('### What happened', '', value('whatHappened') || '(not written yet)', '');
    lines.push('### What I expected', '', value('whatExpected') || '(not written yet)', '');
    lines.push('### Steps to reproduce', '', value('steps') || '(not written yet)', '');
    lines.push('### App and device', '');
    lines.push('- App version: ' + (value('appVersion') || 'unknown'));
    lines.push('- Device and Android version: ' + (value('device') || 'unknown'), '');
    var log = value('log');
    if (log) {
      lines.push('### Log', '', '```text', fence(log), '```', '');
    }
    return lines.join('\n');
  }

  function plainReport() {
    return buildTitle() + '\n\n' + buildBody();
  }

  function setStatus(text) {
    var status = document.getElementById('form-status');
    if (status) {
      status.textContent = text;
    }
  }

  form.addEventListener('submit', function (event) {
    event.preventDefault();
    if (!value('whatHappened')) {
      setStatus('Write one line about what happened first.');
      document.getElementById('whatHappened').focus();
      return;
    }
    var url = ISSUE_URL
      + '?labels=' + encodeURIComponent(LABELS)
      + '&title=' + encodeURIComponent(buildTitle())
      + '&body=' + encodeURIComponent(buildBody());
    setStatus('Opening GitHub…');
    window.open(url, '_blank', 'noopener');
  });

  document.getElementById('copy-btn').addEventListener('click', async function () {
    var text = plainReport();
    try {
      await navigator.clipboard.writeText(text);
      setStatus('Report copied.');
    } catch (error) {
      /* Older browsers and denied clipboard access: copy from a hidden textarea. */
      var area = document.createElement('textarea');
      area.value = text;
      area.setAttribute('readonly', '');
      area.className = 'clipboard-fallback';
      document.body.appendChild(area);
      area.select();
      var ok = document.execCommand('copy');
      document.body.removeChild(area);
      setStatus(ok ? 'Report copied.' : 'Copy failed. Select the text with your finger or mouse.');
    }
  });
})();
