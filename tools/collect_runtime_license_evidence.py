"""Inventory exact cached inputs after Gradle resolves a locked runtime graph.

Evidence only: this is NOT an automatic license-compliance or release approval.
It does not execute dependencies, extract archive paths, or inspect credentials.
"""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import tempfile
import zipfile
import xml.etree.ElementTree as ET

MAX_NOTICE_BYTES = 2 * 1024 * 1024
MAX_NESTED_BYTES = 128 * 1024 * 1024
MAX_POM_BYTES = 8 * 1024 * 1024
COORDINATE = re.compile(r'[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+-]+')


def valid_coordinate(value):
    return (isinstance(value, str) and COORDINATE.fullmatch(value) is not None
            and all(part not in {'.', '..'} for part in value.split(':')))


def confined(root, candidate):
    if not candidate.resolve().is_relative_to(root.resolve()):
        raise ValueError('Evidence path leaves its designated directory')
    return candidate



def locked_modules(lock_text, configuration):
    modules = []
    for line in lock_text.splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        if line.count('=') != 1:
            raise ValueError('Malformed Gradle lock entry')
        coordinate, configurations = line.split('=', 1)
        if coordinate == 'empty':
            continue
        if not valid_coordinate(coordinate) or not configurations or '' in configurations.split(','):
            raise ValueError(f'Invalid locked module: {coordinate}')
        if configuration in configurations.split(','):
            modules.append(coordinate)
    if not modules:
        raise ValueError(f'No locked modules for {configuration}')
    if len(set(modules)) != len(modules):
        raise ValueError(f'Duplicate locked modules for {configuration}')
    return sorted(modules)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def archive_notices(data, output, prefix=''):
    """Only hashes are filenames; entry names remain evidence, never paths to extract."""
    results = []
    with zipfile.ZipFile(io.BytesIO(data) if isinstance(data, bytes) else data) as archive:
        for entry in sorted(archive.infolist(), key=lambda e: e.filename):
            name = entry.filename
            if entry.is_dir():
                continue
            if (Path(name).suffix.lower() in ('', '.md', '.txt', '.html', '.htm', '.json', '.xml', '.rst')
                    and any(word in name.lower() for word in ('license', 'notice', 'copying', 'copyright'))):
                if not 0 < entry.file_size <= MAX_NOTICE_BYTES:
                    raise ValueError(f'Empty or oversized notice: {name}')
                with archive.open(entry) as source:
                    content = source.read(MAX_NOTICE_BYTES + 1)
                if not 0 < len(content) <= MAX_NOTICE_BYTES:
                    raise ValueError(f'Empty or oversized notice: {name}')
                sha = digest(content)
                confined(output, output / f'{sha}.txt').write_bytes(content)
                results.append({'entry': prefix + name, 'sha256': sha, 'bytes': len(content)})
            if not prefix and name == 'classes.jar':
                if entry.file_size > MAX_NESTED_BYTES:
                    raise ValueError('Nested classes.jar exceeds evidence size limit')
                # A nested archive needs random access. Spool large members to disk rather
                # than materializing a second copy of the complete dependency in memory.
                with archive.open(entry) as source, tempfile.SpooledTemporaryFile(max_size=MAX_NOTICE_BYTES) as nested:
                    total = 0
                    while chunk := source.read(64 * 1024):
                        total += len(chunk)
                        if total > MAX_NESTED_BYTES:
                            raise ValueError('Nested classes.jar exceeds evidence size limit')
                        nested.write(chunk)
                    nested.seek(0)
                    results.extend(archive_notices(nested, output, 'classes.jar!/'))
    return results


def cached_row(cache, coordinate, notices_dir):
    module_dir = confined(cache, cache.joinpath(*coordinate.split(':')))
    row = {'coordinate': coordinate, 'artifacts': [], 'poms': []}
    for path in sorted(module_dir.glob('*/*')):
        if path.suffix not in ('.pom', '.aar', '.jar') or path.name.endswith(('-sources.jar', '-javadoc.jar')):
            continue
        confined(cache, path)
        if not path.is_file():
            raise ValueError('Cache entry is not a regular file')
        if path.suffix == '.pom':
            if path.stat().st_size > MAX_POM_BYTES:
                raise ValueError('POM exceeds evidence size limit')
            with path.open('rb') as source:
                raw = source.read(MAX_POM_BYTES + 1)
            if len(raw) > MAX_POM_BYTES:
                raise ValueError('POM exceeds evidence size limit')
            tree = ET.fromstring(raw)
            if tree.tag.split('}')[-1] != 'project':
                raise ValueError('Expected Maven project metadata')
            licenses = [{key: item.findtext('{*}' + key, default='')
                         for key in ('name', 'url')}
                        for item in tree.findall('{*}licenses/{*}license')]
            row['poms'].append({'file': path.name, 'sha256': digest(raw), 'licenses': licenses})
        else:
            with path.open('rb') as source:
                checksum = hashlib.sha256()
                while chunk := source.read(64 * 1024):
                    checksum.update(chunk)
                source.seek(0)
                notices = archive_notices(source, notices_dir)
            row['artifacts'].append({'file': path.name, 'sha256': checksum.hexdigest(), 'notices': notices})
    row['cached_evidence_present'] = bool(row['poms'] or row['artifacts'])
    return row


def inventory(lock_path, cache, configuration, output):
    lock = lock_path.read_bytes()
    coordinates = locked_modules(lock.decode('utf-8'), configuration)
    output.mkdir(parents=True, exist_ok=True)
    notices_dir = confined(output, output / 'notices')
    # A rejected POM/archive never publishes a partly collected evidence set.
    with tempfile.TemporaryDirectory(dir=output) as temp:
        stage = Path(temp)
        staged_notices = stage / 'notices'
        staged_notices.mkdir()
        modules = [cached_row(cache, coord, staged_notices) for coord in coordinates]
        report = {'schema_version': 1, 'configuration': configuration, 'lock_sha256': digest(lock),
                  'release_approved': False,
                  'limitations': ['Cache evidence is not a resolved-artifact selection proof.',
                                  'POM licenses may be inherited, incomplete, or refer to additional terms.',
                                  'Missing embedded notices require upstream review, not automatic approval.',
                                  'Reconcile with the final APK/AAB and retain all required attributions.'],
                  'modules': modules}
        staged_report = stage / 'inventory.json'
        staged_report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        notices_dir.mkdir(exist_ok=True)
        for notice in staged_notices.iterdir():
            notice.replace(notices_dir / notice.name)
        staged_report.replace(output / 'inventory.json')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lock', type=Path, default=Path('app/gradle.lockfile'))
    parser.add_argument('--cache', type=Path, required=True)
    parser.add_argument('--configuration', default='optimizedRuntimeClasspath')
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    report = inventory(args.lock, args.cache, args.configuration, args.output)
    missing = [row['coordinate'] for row in report['modules'] if not row['cached_evidence_present']]
    print(json.dumps({'modules': len(report['modules']), 'missing_cache_evidence': missing,
                      'release_approved': False}))
    if missing:
        raise SystemExit('Incomplete runtime cache evidence; see inventory.json')


if __name__ == '__main__':
    main()
