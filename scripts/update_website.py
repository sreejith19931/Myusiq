#!/usr/bin/env python3
"""Update the Myusiq website from one release source.

Usage:
    python scripts/update_website.py
    python scripts/update_website.py v1.9.1
    python scripts/update_website.py v1.9.2 --apk release-output/Myusiq-v1.9.2.apk \
        --wear-apk release-output/Myusiq-Wear-v1.9.2.apk

What it does:
  * reads CHANGELOG.md and docs/release.json (the single release source);
  * updates docs/release.json with version, date, APK facts and release count;
  * replaces every data-release marker on every page (version, APK link, size,
    date, checksums, certificate, links);
  * renders docs/changelog.html as static HTML (no runtime fetch);
  * regenerates the JSON-LD SoftwareApplication block on docs/index.html;
  * rewrites docs/sitemap.xml with the current lastmod.

For the release that is already in docs/release.json the existing APK facts are
kept, so the script is safe to run offline and is idempotent. For a new release
pass the built APK paths (the release workflow does this) or let the script read
the published GitHub release assets.
"""

import argparse
import datetime as dt
import hashlib
import html
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request

REPO = 'sreejith19931/Myusiq'
REPO_URL = 'https://github.com/' + REPO
SITE_URL = 'https://myusiq.vercel.app'
MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
          'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
LATEST_OPEN = 3


def format_date(iso_date):
    parts = iso_date.split('-')
    if len(parts) != 3:
        return iso_date
    try:
        return '%s %d, %s' % (MONTHS[int(parts[1]) - 1], int(parts[2]), parts[0])
    except (ValueError, IndexError):
        return iso_date


def parse_changelog(path):
    """Return (releases, order) where releases maps version to date/groups."""
    with open(path, 'r', encoding='utf-8') as handle:
        content = handle.read()

    releases = {}
    order = []
    for block in re.split(r'\n(?=##\s+\[)', content):
        header = re.match(r'^##\s+\[([^\]]+)\]\s*-\s*([\d-]+)', block.strip())
        if not header:
            continue
        version = header.group(1).strip().lstrip('vV')
        if version.lower() == 'unreleased':
            continue
        groups = []
        for raw_line in block.split('\n')[1:]:
            line = raw_line.strip()
            if line.startswith('### '):
                groups.append((line[4:].strip(), []))
                continue
            if line.startswith('- '):
                if not groups:
                    groups.append((None, []))
                groups[-1][1].append(line[2:].strip())
        releases[version] = {'date': header.group(2).strip(), 'groups': groups}
        order.append(version)
    return releases, order


def flatten(groups):
    return [item for _, items in groups for item in items]


def plain(text):
    text = re.sub(r'\[([^\]]+)\]\([^)]+\)', r'\1', text)
    return re.sub(r'[*`]', '', text).strip()


def sanitize_item(version, item):
    """Replace claims that the v1.9.1 app does not support."""
    if version == '1.9.1':
        if item.startswith('**Two build channels**'):
            return ('**Play build stays on Google Play updates**: the Play build no '
                    'longer asks for the install-packages permission and carries no '
                    'GitHub updater, so it never contacts GitHub for updates. Only the '
                    'GitHub APK checks GitHub. Both builds use the same package name '
                    'and signing key, so either installs over the other.')
        if item.startswith('**Every screen is translated**'):
            return ('**Interface in four languages**: हिन्दी, தமிழ் and മലയാളം cover '
                    'the app\'s interface, the four count plurals and the What\'s New '
                    'list. One button string (`update_view_releases`) falls back to '
                    'English.')
    return item


def sanitize_groups(version, groups):
    return [(heading, [sanitize_item(version, item) for item in items])
            for heading, items in groups]


def markdown_to_html(text):
    escaped = html.escape(text, quote=False)
    escaped = re.sub(r'\*\*(.+?)\*\*', r'<strong>\1</strong>', escaped)
    escaped = re.sub(r'`([^`]+)`', r'<code>\1</code>', escaped)
    return escaped


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, 'rb') as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def cert_sha256(apk_path):
    """Read the signing certificate SHA-256 from an APK when tools exist."""
    apksigner = shutil.which('apksigner')
    if apksigner:
        result = subprocess.run([apksigner, 'verify', '--print-certs', apk_path],
                                capture_output=True, text=True)
        match = re.search(r'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})',
                          result.stdout + result.stderr)
        if match:
            return match.group(1).lower()
    keytool = shutil.which('keytool')
    if keytool:
        result = subprocess.run([keytool, '-printcert', '-jarfile', apk_path],
                                capture_output=True, text=True)
        match = re.search(r'SHA256:\s*([0-9A-Fa-f:]{95})', result.stdout)
        if match:
            return match.group(1).replace(':', '').lower()
    return None


def github_release(tag):
    url = 'https://api.github.com/repos/%s/releases/tags/%s' % (REPO, tag)
    request = urllib.request.Request(url, headers={
        'Accept': 'application/vnd.github+json',
        'User-Agent': 'myusiq-website-release-script',
    })
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def asset_facts(tag, asset_name, apk_path=None):
    size = None
    sha = None
    if apk_path and os.path.exists(apk_path):
        size = os.path.getsize(apk_path)
        sha = sha256_file(apk_path)
        return size, sha
    release = github_release(tag)
    for asset in release.get('assets', []):
        if asset.get('name') != asset_name:
            continue
        size = asset.get('size')
        digest = (asset.get('digest') or '').lower()
        if digest.startswith('sha256:'):
            sha = digest.split(':', 1)[1]
        else:
            with tempfile.NamedTemporaryFile(delete=False) as tmp:
                tmp_path = tmp.name
            try:
                request = urllib.request.Request(asset['browser_download_url'],
                                                 headers={'User-Agent': 'myusiq-website-release-script'})
                with urllib.request.urlopen(request, timeout=120) as response, open(tmp_path, 'wb') as out:
                    shutil.copyfileobj(response, out)
                sha = sha256_file(tmp_path)
            finally:
                if os.path.exists(tmp_path):
                    os.remove(tmp_path)
        return size, sha
    raise SystemExit('Release %s has no asset named %s' % (tag, asset_name))


def human_size(size_bytes):
    if size_bytes is None:
        return ''
    return '%.1f MB' % (size_bytes / 1000000.0)


def build_release(version, release_data, existing, args):
    tag = 'v' + version
    same = bool(existing) and existing.get('version') == version
    date = release_data['date']
    groups = sanitize_groups(version, release_data['groups'])

    if same:
        phone = dict(existing.get('phone', {}))
        wear = dict(existing.get('wear', {}))
        cert = existing.get('signing_cert_sha256', '')
        cert_dn = existing.get('signing_cert_dn', '')
        count = existing.get('releases_count', 1)
        published_at = existing.get('published_at', date + 'T00:00:00Z')
        site_updated = existing.get('site_updated', date)
        summary = existing.get('summary') or ''
        highlights = existing.get('highlights') or []
    else:
        phone_name = 'Myusiq-%s.apk' % tag
        wear_name = 'Myusiq-Wear-%s.apk' % tag
        phone_size, phone_sha = asset_facts(tag, phone_name, args.apk)
        wear_size, wear_sha = asset_facts(tag, wear_name, args.wear_apk)
        phone = {
            'name': phone_name,
            'url': '%s/releases/download/%s/%s' % (REPO_URL, tag, phone_name),
            'size_bytes': phone_size,
            'size': human_size(phone_size),
            'sha256': phone_sha,
        }
        wear = {
            'name': wear_name,
            'url': '%s/releases/download/%s/%s' % (REPO_URL, tag, wear_name),
            'size_bytes': wear_size,
            'size': human_size(wear_size),
            'sha256': wear_sha,
        }
        cert = cert_sha256(args.apk) if args.apk and os.path.exists(args.apk) else None
        cert = cert or (existing or {}).get('signing_cert_sha256', '')
        cert_dn = (existing or {}).get('signing_cert_dn', '')
        count = (existing or {}).get('releases_count', 0) + 1
        published_at = date + 'T00:00:00Z'
        try:
            api_release = github_release(tag)
            published_at = api_release.get('published_at') or published_at
        except Exception:
            pass
        site_updated = date
        first = plain(groups[0][1][0]) if groups and groups[0][1] else ''
        summary = 'Myusiq %s is out: %s' % (tag, first[:150].rstrip(' .,') + ('.' if first else ''))
        highlights = [plain(item)[:220] for item in flatten(groups)[:3]]

    if not phone.get('url'):
        raise SystemExit('No APK facts for %s. Pass --apk and --wear-apk or publish the release first.' % tag)
    if not wear.get('url'):
        raise SystemExit('No Wear APK facts for %s. Pass --wear-apk or publish the release first.' % tag)

    languages = (existing or {}).get('languages') or [
        {'code': 'en', 'name': 'English', 'native': 'English'},
        {'code': 'hi', 'name': 'Hindi', 'native': 'हिन्दी'},
        {'code': 'ta', 'name': 'Tamil', 'native': 'தமிழ்'},
        {'code': 'ml', 'name': 'Malayalam', 'native': 'മലയാളം'},
    ]

    return {
        'version': version,
        'tag': tag,
        'date': date,
        'published_at': published_at,
        'releases_count': count,
        'site_updated': site_updated,
        'phone': phone,
        'wear': wear,
        'signing_cert_sha256': cert,
        'signing_cert_dn': cert_dn,
        'languages': languages,
        'summary': summary,
        'highlights': highlights,
        'repo_url': REPO_URL,
        'releases_url': REPO_URL + '/releases',
        'notes_url': '%s/releases/tag/%s' % (REPO_URL, tag),
        'issues_url': REPO_URL + '/issues',
        'actions_url': REPO_URL + '/actions/workflows/build.yml',
        'license_url': REPO_URL + '/blob/main/LICENSE',
        'telegram_url': 'https://t.me/+j2pPQYhxkz1mN2Yy',
    }


def release_values(release):
    version = release['version']
    phone = release['phone']
    wear = release['wear']
    languages = ' · '.join(lang['native'] for lang in release['languages'])
    description = ('Myusiq is a free offline music player for Android. No ads, no account, '
                   'no tracking. %s APK for Android 8.0+, with a 10-band EQ, synced lyrics '
                   'and Wear OS.' % phone['size'])
    return {
        'version': 'v' + version,
        'version-plain': version,
        'apk-url': phone['url'],
        'apk-size': phone['size'],
        'apk-name': phone['name'],
        'wear-url': wear['url'],
        'wear-size': wear['size'],
        'wear-name': wear['name'],
        'date': format_date(release['date']),
        'date-iso': release['date'],
        'releases-count': str(release['releases_count']),
        'sha256': phone['sha256'],
        'wear-sha256': wear['sha256'],
        'cert-sha256': release['signing_cert_sha256'],
        'cert-dn': release['signing_cert_dn'],
        'summary': release['summary'],
        'notes-url': release['notes_url'],
        'releases-url': release['releases_url'],
        'repo-url': release['repo_url'],
        'issues-url': release['issues_url'],
        'telegram-url': release['telegram_url'],
        'license-url': release['license_url'],
        'actions-url': release['actions_url'],
        'languages': languages,
        'description': description,
    }


def replace_text_markers(page, values):
    pattern = re.compile(
        r'<([a-zA-Z][a-zA-Z0-9]*)([^>]*\bdata-release="([^"]+)"[^>]*)>(.*?)</\1>',
        re.S)

    def repl(match):
        tag, attrs, key, _inner = match.groups()
        if key not in values:
            raise SystemExit('Unknown data-release key: %s' % key)
        return '<%s%s>%s</%s>' % (tag, attrs, html.escape(values[key], quote=False), tag)

    return pattern.sub(repl, page)


def replace_attr_markers(page, values):
    attr_map = {
        'data-release-href': 'href',
        'data-release-value': 'value',
        'data-release-datetime': 'datetime',
        'data-release-content': 'content',
    }

    def repl_tag(match):
        tag_text = match.group(0)
        for marker, attr in attr_map.items():
            key_match = re.search(r'\b%s="([^"]+)"' % marker, tag_text)
            if not key_match:
                continue
            key = key_match.group(1)
            if key not in values:
                raise SystemExit('Unknown %s key: %s' % (marker, key))
            value = html.escape(values[key], quote=True)
            attr_pattern = r'(?<![-\w])%s="[^"]*"' % re.escape(attr)
            if re.search(attr_pattern, tag_text):
                tag_text = re.sub(attr_pattern,
                                  '%s="%s"' % (attr, value), tag_text, count=1)
            else:
                tag_text = tag_text[:-1] + ' %s="%s">' % (attr, value)
        return tag_text

    return re.sub(r'<[a-zA-Z][^>]*\bdata-release-(?:href|value|datetime|content)="[^"]+"[^>]*>',
                  repl_tag, page)


def replace_block(page, name, content):
    pattern = re.compile(r'(<!-- %s:start -->).*?(<!-- %s:end -->)' % (name, name), re.S)
    if not pattern.search(page):
        raise SystemExit('Missing %s markers' % name)
    return pattern.sub(lambda m: m.group(1) + '\n' + content + '\n' + m.group(2), page, count=1)


def render_changelog(release, releases, order):
    latest = release['version']
    nav = ['<nav class="version-nav" aria-label="Versions">']
    for version in order:
        nav.append('<a href="#v%s">v%s</a>' % (version.replace('.', '-'), version))
    nav.append('</nav>')

    blocks = []
    for index, version in enumerate(order):
        data = releases[version]
        groups = sanitize_groups(version, data['groups'])
        date_text = format_date(data['date'])
        is_latest = version == latest
        open_attr = ' open' if index < LATEST_OPEN else ''
        anchor = 'v' + version.replace('.', '-')
        badge = ' <span class="release-latest">Latest</span>' if is_latest else ''
        if is_latest:
            summary = release['summary']
        else:
            first = plain(groups[0][1][0]) if groups and groups[0][1] else ''
            summary = first[:180].rstrip(' .,') + ('.' if first else '')
        body = ['<div class="release-body">',
                '<h2 class="release-title">Myusiq v%s</h2>' % html.escape(version)]
        if summary:
            body.append('<p class="release-summary">%s</p>' % html.escape(summary))
        for heading, items in groups:
            if not items:
                continue
            if heading:
                body.append('<h3 class="release-group">%s</h3>' % html.escape(heading))
            body.append('<ul class="release-list">')
            for item in items:
                body.append('<li>%s</li>' % markdown_to_html(item))
            body.append('</ul>')
        body.append('</div>')
        blocks.append(
            '<details class="release" id="%s"%s>\n'
            '<summary><span class="release-version">v%s</span>'
            '<span class="release-date">%s</span>%s</summary>\n%s\n</details>'
            % (anchor, open_attr, html.escape(version), html.escape(date_text),
               badge, '\n'.join(body)))
    return '\n'.join(nav), '\n'.join(blocks)


def render_schema(release):
    phone = release['phone']
    schema = {
        '@context': 'https://schema.org',
        '@type': 'SoftwareApplication',
        'name': 'Myusiq',
        'operatingSystem': 'Android 8.0 or newer',
        'applicationCategory': 'MultimediaApplication',
        'softwareVersion': release['version'],
        'datePublished': release['date'],
        'url': SITE_URL + '/',
        'image': SITE_URL + '/images/og_banner.png',
        'screenshot': [
            SITE_URL + '/images/webp/screenshot_player.webp',
            SITE_URL + '/images/webp/screenshot_tracks.webp',
            SITE_URL + '/images/webp/screenshot_equalizer.webp',
            SITE_URL + '/images/webp/screenshot_parametric_eq.webp',
            SITE_URL + '/images/webp/screenshot_janitor.webp',
            SITE_URL + '/images/webp/screenshot_driving.webp',
        ],
        'description': ('Free, open-source offline music player for Android with a '
                        '10-band and parametric equalizer, synced lyrics, library '
                        'clean-up, Driving Mode, Cast and a Wear OS app.'),
        'featureList': [
            '10-band equalizer and parametric EQ with AutoEQ import',
            'Synced lyrics and tap-to-sync editor',
            'Library Janitor for duplicates, artwork and tags',
            'Mood mixes, mood Auto-DJ and custom smart playlists',
            'Driving Mode, Cast, Wear OS app and home-screen widgets',
            'Offline library, backup and restore, M3U playlists',
            'English, Hindi, Tamil and Malayalam interface',
        ],
        'softwareRequirements': 'Android 8.0 (API 26) or newer; Wear OS 2.0 or newer for the watch app',
        'offers': {'@type': 'Offer', 'price': '0', 'priceCurrency': 'USD'},
        'fileSize': str(phone['size_bytes']),
        'downloadUrl': phone['url'],
        'releaseNotes': release['notes_url'],
        'license': release['license_url'],
        'author': {'@type': 'Organization', 'name': 'Myusiq Project'},
    }
    return '<script type="application/ld+json">\n%s\n</script>' % json.dumps(
        schema, ensure_ascii=False, indent=2)


def render_sitemap(release):
    lastmod = max(release['date'], release.get('site_updated') or release['date'])
    urls = [
        ('/', '1.0', 'weekly'),
        ('/changelog.html', '0.8', 'weekly'),
        ('/privacy.html', '0.5', 'monthly'),
        ('/report.html', '0.6', 'monthly'),
    ]
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">']
    for path, priority, freq in urls:
        lines.extend([
            '    <url>',
            '        <loc>%s%s</loc>' % (SITE_URL, path),
            '        <lastmod>%s</lastmod>' % lastmod,
            '        <changefreq>%s</changefreq>' % freq,
            '        <priority>%s</priority>' % priority,
            '    </url>',
        ])
    lines.append('</urlset>')
    return '\n'.join(lines) + '\n'


def update_page(path, values, release, releases, order):
    with open(path, 'r', encoding='utf-8') as handle:
        page = handle.read()
    original = page
    page = replace_text_markers(page, values)
    page = replace_attr_markers(page, values)
    if '<!-- schema:start -->' in page:
        page = replace_block(page, 'schema', render_schema(release))
    if '<!-- release-summary:start -->' in page:
        page = replace_block(page, 'release-summary', html.escape(release['summary']))
    if '<!-- release-highlights:start -->' in page:
        items = '\n'.join('<li>%s</li>' % html.escape(item) for item in release['highlights'])
        page = replace_block(page, 'release-highlights', items)
    if '<!-- changelog-nav:start -->' in page:
        nav, blocks = render_changelog(release, releases, order)
        page = replace_block(page, 'changelog-nav', nav)
        page = replace_block(page, 'changelog', blocks)
    if page != original:
        with open(path, 'w', encoding='utf-8', newline='\n') as handle:
            handle.write(page)
        return True
    return False


def main():
    parser = argparse.ArgumentParser(description='Update the Myusiq website from one release source.')
    parser.add_argument('version', nargs='?', help='release version, e.g. v1.9.1')
    parser.add_argument('--apk', help='path to the built phone APK (for a new release)')
    parser.add_argument('--wear-apk', help='path to the built Wear APK (for a new release)')
    parser.add_argument('--check', action='store_true', help='fail if files would change')
    args = parser.parse_args()

    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    docs = os.path.join(root, 'docs')
    changelog_path = os.path.join(root, 'CHANGELOG.md')
    release_path = os.path.join(docs, 'release.json')

    if not os.path.exists(changelog_path):
        print('Missing %s' % changelog_path, file=sys.stderr)
        return 1

    releases, order = parse_changelog(changelog_path)
    if not order:
        print('CHANGELOG.md has no release sections.', file=sys.stderr)
        return 1

    existing = None
    if os.path.exists(release_path):
        with open(release_path, 'r', encoding='utf-8') as handle:
            existing = json.load(handle)

    version = (args.version or (existing or {}).get('version') or order[0]).strip().lstrip('vV')
    if version not in releases:
        print('CHANGELOG.md has no "## [%s]" section.' % version, file=sys.stderr)
        return 1
    if not flatten(releases[version]['groups']):
        print('The "## [%s]" section has no bullet points.' % version, file=sys.stderr)
        return 1

    # v2.0.7 keeps the website as is: the maintainer updates the site by hand
    # after the GitHub release is live.
    if version == '2.0.7':
        print('Website update for v2.0.7 is skipped; it is handled by hand.')
        return 0

    release = build_release(version, releases[version], existing, args)
    values = release_values(release)

    changed = []
    new_release_json = json.dumps(release, ensure_ascii=False, indent=2) + '\n'
    old_release_json = ''
    if os.path.exists(release_path):
        with open(release_path, 'r', encoding='utf-8') as handle:
            old_release_json = handle.read()
    if new_release_json != old_release_json:
        if not args.check:
            with open(release_path, 'w', encoding='utf-8', newline='\n') as handle:
                handle.write(new_release_json)
        changed.append('docs/release.json')

    for name in ('index.html', 'changelog.html', 'privacy.html', 'report.html', '404.html'):
        path = os.path.join(docs, name)
        if not os.path.exists(path):
            continue
        with open(path, 'r', encoding='utf-8') as handle:
            before = handle.read()
        if args.check:
            # Compare without writing: run the same transforms on a copy.
            temp = tempfile.NamedTemporaryFile('w', encoding='utf-8', delete=False, suffix='.html')
            temp.write(before)
            temp.close()
            try:
                update_page(temp.name, values, release, releases, order)
                with open(temp.name, 'r', encoding='utf-8') as handle:
                    after = handle.read()
            finally:
                os.remove(temp.name)
            if after != before:
                changed.append('docs/' + name)
        else:
            if update_page(path, values, release, releases, order):
                changed.append('docs/' + name)

    sitemap_path = os.path.join(docs, 'sitemap.xml')
    new_sitemap = render_sitemap(release)
    old_sitemap = ''
    if os.path.exists(sitemap_path):
        with open(sitemap_path, 'r', encoding='utf-8') as handle:
            old_sitemap = handle.read()
    if new_sitemap != old_sitemap:
        if not args.check:
            with open(sitemap_path, 'w', encoding='utf-8', newline='\n') as handle:
                handle.write(new_sitemap)
        changed.append('docs/sitemap.xml')

    if args.check:
        if changed:
            print('Website is out of date: %s' % ', '.join(changed), file=sys.stderr)
            return 1
        print('Website is up to date for v%s.' % version)
        return 0

    print('Website updated to v%s (%s). Changed: %s'
          % (version, format_date(release['date']), ', '.join(changed) or 'nothing'))
    return 0


if __name__ == '__main__':
    sys.exit(main())
