"""Verify preserved runtime legal evidence and its byte-identical APK packaging."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import zipfile

if __package__:
    from .collect_runtime_license_evidence import MAX_NOTICE_BYTES, confined, locked_modules, valid_coordinate
else:  # Direct invocation from CI, not a package import.
    from collect_runtime_license_evidence import MAX_NOTICE_BYTES, confined, locked_modules, valid_coordinate

ROOT = Path(__file__).resolve().parents[1]
LEGAL = ROOT / 'app/src/main/assets/legal'


def digest_value(value):
    if not isinstance(value, str) or re.fullmatch(r'[0-9a-f]{64}', value) is None:
        raise ValueError('Malformed SHA-256 evidence digest')
    return value


def records(value, field):
    if not isinstance(value, dict) or not isinstance(value.get(field), list):
        raise ValueError('Missing evidence list: ' + field)
    rows = value[field]
    if not all(isinstance(row, dict) for row in rows):
        raise ValueError('Malformed evidence records: ' + field)
    return rows


def reviewed_modules(report, lock):
    """Both the frozen and freshly collected reports must independently bind this runtime graph."""
    if (not isinstance(report, dict) or type(report.get('schema_version')) is not int
            or report['schema_version'] != 1 or report.get('release_approved') is not False
            or report.get('configuration') not in ('releaseRuntimeClasspath', 'optimizedRuntimeClasspath')
            or report.get('lock_sha256') != hashlib.sha256(lock).hexdigest()):
        raise ValueError('Invalid runtime inventory metadata or lock digest')
    expected = locked_modules(lock.decode('utf-8'), report['configuration'])
    modules = records(report, 'modules')
    coordinates = []
    for module in modules:
        coordinate = module.get('coordinate')
        if not valid_coordinate(coordinate):
            raise ValueError('Invalid inventory coordinate')
        coordinates.append(coordinate)
        binaries, poms = records(module, 'artifacts'), records(module, 'poms')
        if not (binaries or poms) or module.get('cached_evidence_present') is not True:
            raise ValueError('Missing runtime evidence for ' + coordinate)
        for artifact in binaries + poms:
            digest_value(artifact.get('sha256'))
            name = artifact.get('file')
            if not isinstance(name, str) or not name or Path(name).name != name or '\\' in name:
                raise ValueError('Invalid evidence filename')
        for pom in poms:
            for license_row in records(pom, 'licenses'):
                if not all(isinstance(license_row.get(key), str) for key in ('name', 'url')):
                    raise ValueError('Incomplete POM license evidence')
        for artifact in binaries:
            for notice in records(artifact, 'notices'):
                digest_value(notice.get('sha256'))  # before using this value as a filename
                if (not isinstance(notice.get('entry'), str) or not notice['entry']
                        or type(notice.get('bytes')) is not int or not 0 < notice['bytes'] <= MAX_NOTICE_BYTES):
                    raise ValueError('Incomplete dependency notice evidence')
    if sorted(coordinates) != expected:
        raise ValueError('Missing, duplicate or unreviewed module in locked runtime inventory')
    return modules


def frozen_modules(legal, lock):
    metadata = confined(legal, legal / 'dependencies/inventory.json')
    modules = reviewed_modules(json.loads(metadata.read_bytes()), lock)
    verified = {}
    for module in modules:
        for artifact in module['artifacts']:
            for notice in artifact['notices']:
                checksum = notice['sha256']
                if checksum not in verified:
                    path = confined(legal, legal / 'dependencies' / (checksum + '.txt'))
                    if path.stat().st_size != notice['bytes'] or hashlib.sha256(path.read_bytes()).hexdigest() != checksum:
                        raise ValueError('Dependency notice bytes changed: ' + module['coordinate'])
                    verified[checksum] = notice['bytes']
                if verified[checksum] != notice['bytes']:
                    raise ValueError('Conflicting sizes for the same dependency notice')
    return modules


def verify_inventory(current_path):
    lock = (ROOT / 'app/gradle.lockfile').read_bytes()
    frozen = frozen_modules(LEGAL, lock)
    if frozen != reviewed_modules(json.loads(current_path.read_bytes()), lock):
        raise ValueError('Resolved dependency evidence changed; review and refresh the legal bundle')


def verify_reviewed_routes(legal, modules):
    """The APK cannot validate itself by omitting the same notice from both sides."""
    docs = json.loads(confined(legal, legal / 'documents.json').read_bytes())
    mappings = json.loads(confined(legal, legal / 'component-licenses.json').read_bytes())
    if not isinstance(docs, list) or not isinstance(mappings, dict):
        raise ValueError('Malformed legal indexes')
    assets = set()
    for row in docs:
        if not isinstance(row, dict):
            raise ValueError('Invalid legal document')
        title, asset = row.get('title'), row.get('asset')
        if (not isinstance(title, str) or not title.strip() or len(title) > 180 or not title.isprintable()
                or not isinstance(asset, str) or not asset.startswith('legal/') or not asset.endswith('.txt')
                or not asset.isprintable() or '\\' in asset or asset in assets
                or any(segment in ('', '.', '..') for segment in asset.split('/'))):
            raise ValueError('Invalid legal title or document route')
        reviewed = confined(legal, legal.joinpath(*asset.split('/')[1:]))
        if not reviewed.is_file() or reviewed.stat().st_size == 0:
            raise ValueError('Missing reviewed legal document: ' + asset)
        assets.add(asset)
    if set(mappings) != {m['coordinate'] for m in modules}:
        raise ValueError('Incomplete runtime license mappings')
    for module in modules:
        routes = mappings[module['coordinate']]
        if not isinstance(routes, list) or not routes or any(not isinstance(r, str) or r not in assets for r in routes):
            raise ValueError('Invalid reviewed license route: ' + module['coordinate'])
        embedded = {'legal/dependencies/' + n['sha256'] + '.txt'
                    for artifact in module['artifacts'] for n in artifact['notices']}
        if not embedded <= set(routes):
            raise ValueError('Missing component attribution: ' + module['coordinate'])


def verify_apk(apk):
    """An empty tree, duplicate ZIP member or extra unreviewed asset is not a match."""
    expected = {}
    for path in LEGAL.rglob('*'):
        if path.is_file():
            confined(LEGAL, path)
            expected['assets/legal/' + path.relative_to(LEGAL).as_posix()] = path
    required = {'assets/legal/' + name for name in ('dependencies/inventory.json', 'documents.json',
                'component-licenses.json', 'project-license.txt', 'project-notice.txt', 'components.txt')}
    if not required <= expected.keys():
        raise ValueError('Missing required local legal assets')
    modules = frozen_modules(LEGAL, (ROOT / 'app/gradle.lockfile').read_bytes())
    verify_reviewed_routes(LEGAL, modules)
    with zipfile.ZipFile(apk) as archive:
        seen = set()
        for member in archive.infolist():
            name = member.filename
            if member.is_dir() or not name.startswith('assets/legal/'):
                continue
            if name in seen or name not in expected:
                raise ValueError('Duplicate or unreviewed APK legal document: ' + name)
            path = expected[name]
            if member.file_size != path.stat().st_size:
                raise ValueError('APK legal document size mismatch: ' + name)
            with archive.open(member) as packed, path.open('rb') as local:
                while chunk := local.read(64 * 1024):
                    if packed.read(len(chunk)) != chunk:
                        raise ValueError('APK legal document mismatch: ' + name)
                if packed.read(1):
                    raise ValueError('APK legal document mismatch: ' + name)
            seen.add(name)
        if seen != expected.keys():
            raise ValueError('Missing APK legal document: ' + sorted(expected.keys() - seen)[0])


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--inventory', type=Path)
    parser.add_argument('--apk', type=Path)
    args = parser.parse_args(argv)
    if not args.inventory and not args.apk:
        parser.error('Provide --inventory or --apk')
    try:
        if args.inventory:
            verify_inventory(args.inventory)
        if args.apk:
            verify_apk(args.apk)
    except (OSError, ValueError, zipfile.BadZipFile, RecursionError) as error:
        parser.exit(1, f'Legal evidence / packaging verification failed: {error}\n')
    print('Legal evidence / packaging verification passed (not a certification)')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
