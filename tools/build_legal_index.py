"""Rebuild the human-readable index over reviewed, vendored license evidence."""
from pathlib import Path
import json
from tempfile import TemporaryDirectory

if __package__:
    from .verify_legal_bundle import confined, frozen_modules
else:
    from verify_legal_bundle import confined, frozen_modules

ROOT = Path(__file__).resolve().parents[1]
LEGAL = ROOT / 'app/src/main/assets/legal'


def build():
    modules = frozen_modules(LEGAL, (ROOT / 'app/gradle.lockfile').read_bytes())
    docs = [
        {'title': 'Firma Mobile — Apache-2.0', 'asset': 'legal/project-license.txt'},
        {'title': 'Firma Mobile — Avisos y atribuciones', 'asset': 'legal/project-notice.txt'},
        {'title': 'Índice de componentes y condiciones', 'asset': 'legal/components.txt'},
    ]
    titles = {
        'Apache-2.0.txt': 'Apache License 2.0 — texto común de bibliotecas',
        'onest-OFL.txt': 'Onest — SIL Open Font License',
        'instrument-serif-OFL.txt': 'Instrument Serif — SIL Open Font License',
        'liberation-LICENSE.txt': 'Liberation Sans — SIL Open Font License',
        'pdfbox-LICENSE.txt': 'PDFBox Android — licencia y componentes adicionales',
        'pdfbox-NOTICE.txt': 'PDFBox Android — avisos de autoría',
        'slf4j-LICENSE.txt': 'SLF4J — licencia MIT',
        'stax2-BSD-2-Clause.txt': 'Stax2 API — BSD de dos cláusulas',
        'google-sdk-terms.txt': 'Componentes Google — condiciones de SDK',
    }
    docs.extend({'title': title, 'asset': 'legal/upstream/' + name} for name, title in titles.items())
    owners = {}
    mappings = {}
    for module in modules:
        coordinate = module['coordinate']
        routes = []
        for artifact in module['artifacts']:
            for notice in artifact['notices']:
                asset = 'legal/dependencies/' + notice['sha256'] + '.txt'
                routes.append(asset)
                owners.setdefault(asset, set()).add(coordinate)
        pom_names = {lic['name'].lower() for pom in module['poms'] for lic in pom['licenses']}
        if any('apache' in name for name in pom_names) or coordinate.startswith(('com.google.guava:', 'commons-codec:')):
            routes.append('legal/upstream/Apache-2.0.txt')
        if coordinate.startswith(('com.google.android.gms:', 'com.google.android.libraries.identity.googleid:')):
            routes.append('legal/upstream/google-sdk-terms.txt')
        if coordinate.startswith('org.slf4j:'):
            routes.append('legal/upstream/slf4j-LICENSE.txt')
        if coordinate.startswith('org.codehaus.woodstox:'):
            routes.append('legal/upstream/stax2-BSD-2-Clause.txt')
        if coordinate.startswith('com.tom-roush:'):
            routes += ['legal/upstream/pdfbox-LICENSE.txt', 'legal/upstream/pdfbox-NOTICE.txt',
                       'legal/upstream/liberation-LICENSE.txt']
        if not routes:
            raise ValueError('No reviewed route for ' + coordinate)
        mappings[coordinate] = sorted(set(routes))
    for index, (asset, components) in enumerate(sorted(owners.items()), 1):
        label = sorted(components)[0]
        if len(components) > 1:
            label += f' (+{len(components) - 1} componentes)'
        docs.append({'title': f'Aviso {index:02d} — {label}', 'asset': asset})
    # Validate all external routes before replacing any generated index. components.txt
    # itself is generated below, so need not exist in a clean output tree.
    for document in docs:
        if not document['asset'].startswith('legal/'):
            raise ValueError('Invalid reviewed license route: ' + document['asset'])
        if document['asset'] != 'legal/components.txt':
            path = confined(LEGAL, LEGAL.joinpath(*document['asset'].split('/')[1:]))
            if not path.is_file() or path.stat().st_size == 0:
                raise ValueError('Missing reviewed license route: ' + document['asset'])
        if len(document['title']) > 180 or not document['title'].strip() or not document['title'].isprintable():
            raise ValueError('Invalid generated legal document title')
    text = ['Componentes de Firma Mobile',
            'Inventario vinculado al bloqueo de dependencias. Los módulos de metadatos pueden no contener código binario.',
            'La licencia de Firma Mobile no sustituye los términos de estas bibliotecas.',
            'Onest e Instrument Serif: SIL Open Font License 1.1 (Google Fonts).',
            'Liberation Sans: datos digitalizados copyright 2010 Google Corporation; copyright 2012 Red Hat, Inc.',
            'Fuentes de avisos adicionales: PDFBox Android v2.0.27.0 (LICENSE.txt y NOTICE.txt), SLF4J v_1.7.36 (LICENSE.txt), Liberation Fonts (LICENSE).',
            'Los avisos de dependencias se preservan íntegros, incluso cuando contienen referencias a herramientas o componentes no usados directamente por esta aplicación.']
    for coordinate, routes in sorted(mappings.items()):
        text.append(coordinate + '\n' + '\n'.join(routes))
    generated = {
        'documents.json': json.dumps(docs, ensure_ascii=False, indent=2) + '\n',
        'component-licenses.json': json.dumps(mappings, ensure_ascii=False, indent=2) + '\n',
        'components.txt': '\n\n'.join(text) + '\n',
    }
    with TemporaryDirectory(dir=LEGAL) as temp:
        for name, value in generated.items():
            (Path(temp) / name).write_text(value, encoding='utf-8')
        for name in generated:
            (Path(temp) / name).replace(LEGAL / name)


if __name__ == '__main__':
    build()
