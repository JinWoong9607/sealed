import ts from 'typescript-eslint';
import { readdirSync } from 'node:fs';
import { relative, resolve, sep } from 'node:path';

const features = readdirSync('src/features', { withFileTypes: true }).filter(d => d.isDirectory()).map(d => d.name);

function boundary(context) {
  const local = file => relative(process.cwd(), file).split(sep).join('/');
  const source = local(context.filename);
  const feature = path => features.find(name => path.startsWith('src/features/' + name + '/'));
  const check = node => {
    const spec = node.source?.value;
    if (!spec || !(spec.startsWith('.') || spec.startsWith('@/'))) return;
    const target = spec.startsWith('@/') ? 'src/' + spec.slice(2) : local(resolve(context.filename, '..', spec));
    const from = feature(source);
    const to = feature(target + '/');
    if (!source.startsWith('src/app/') &&
      (target.startsWith('src/app/') || (to && from !== to))) {
      context.report({ node, message: 'Compose features in app/routes. Shared modules must remain independent.' });
    }
  };
  return { ImportDeclaration: check, ExportNamedDeclaration: check, ExportAllDeclaration: check };
}

export default [{
  files: ['src/**/*.{ts,tsx}'],
  languageOptions: { parser: ts.parser },
  plugins: { sealed: { rules: { boundaries: { create: boundary } } } },
  rules: { 'sealed/boundaries': 'error' },
}];
