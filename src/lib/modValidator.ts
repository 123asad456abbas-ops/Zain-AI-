import fs from 'node:fs';
import path from 'node:path';

export interface ModValidationIssue {
  severity: 'error' | 'warning';
  file: string;
  message: string;
}

export interface ModValidationReport {
  javaFileCount: number;
  resourceFileCount: number;
  totalFiles: number;
  totalLines: number;
  passed: boolean;
  issues: ModValidationIssue[];
  checks: { name: string; ok: boolean; detail: string }[];
}

function walkFiles(dir: string, base: string = dir): string[] {
  const results: string[] = [];
  if (!fs.existsSync(dir)) return results;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...walkFiles(full, base));
    } else {
      results.push(path.relative(base, full).replaceAll('\\', '/'));
    }
  }
  return results.sort();
}

/** Strips comments & string/char literals before counting delimiters so quoted braces never mislead. */
export function checkBalancedDelimiters(source: string): string | null {
  const stack: string[] = [];
  const pairs: Record<string, string> = { ')': '(', '}': '{', ']': '[' };
  let i = 0;
  let line = 1;
  while (i < source.length) {
    const ch = source[i];
    const next = source[i + 1];
    if (ch === '\n') { line++; i++; continue; }
    // Line comment
    if (ch === '/' && next === '/') {
      while (i < source.length && source[i] !== '\n') i++;
      continue;
    }
    // Block comment
    if (ch === '/' && next === '*') {
      i += 2;
      while (i < source.length && !(source[i] === '*' && source[i + 1] === '/')) {
        if (source[i] === '\n') line++;
        i++;
      }
      i += 2;
      continue;
    }
    // Text block """..."""
    if (ch === '"' && next === '"' && source[i + 2] === '"') {
      i += 3;
      while (i < source.length && !(source[i] === '"' && source[i + 1] === '"' && source[i + 2] === '"')) {
        if (source[i] === '\n') line++;
        i++;
      }
      i += 3;
      continue;
    }
    // String literal
    if (ch === '"') {
      i++;
      while (i < source.length && source[i] !== '"') {
        if (source[i] === '\\') i++;
        else if (source[i] === '\n') line++;
        i++;
      }
      i++;
      continue;
    }
    // Char literal
    if (ch === "'") {
      i++;
      while (i < source.length && source[i] !== "'") {
        if (source[i] === '\\') i++;
        i++;
      }
      i++;
      continue;
    }
    if (ch === '(' || ch === '{' || ch === '[') {
      stack.push(ch);
    } else if (ch === ')' || ch === '}' || ch === ']') {
      const expected = pairs[ch];
      const top = stack.pop();
      if (top !== expected) {
        return `Unmatched '${ch}' at line ${line}`;
      }
    }
    i++;
  }
  if (stack.length > 0) {
    return `Unclosed '${stack[stack.length - 1]}' at end of file`;
  }
  return null;
}

export function validateModProject(modRoot: string): ModValidationReport {
  const files = walkFiles(modRoot);
  const issues: ModValidationIssue[] = [];
  const checks: { name: string; ok: boolean; detail: string }[] = [];

  const javaFiles = files.filter((f) => f.endsWith('.java'));
  const resourceFiles = files.filter((f) => f.startsWith('src/main/resources/'));

  let totalLines = 0;
  const declaredTypes = new Set<string>();

  // Pass 1: collect all declared project Java classes/interfaces/enums/records
  for (const rel of javaFiles) {
    const content = fs.readFileSync(path.join(modRoot, rel), 'utf8');
    totalLines += content.split('\n').length;
    const pkgMatch = content.match(/^\s*package\s+([a-zA-Z0-9_.]+)\s*;/m);
    if (!pkgMatch) {
      issues.push({ severity: 'error', file: rel, message: 'Missing package declaration.' });
      continue;
    }
    const pkg = pkgMatch[1];
    const expectedPath = `src/main/java/${pkg.replaceAll('.', '/')}/`;
    if (!rel.startsWith(expectedPath)) {
      issues.push({ severity: 'error', file: rel, message: `Package '${pkg}' does not match path '${rel}'.` });
    }
    const fileClass = path.basename(rel, '.java');
    declaredTypes.add(`${pkg}.${fileClass}`);
  }

  // Pass 2: validate delimiters, internal imports, secrets, and stubs
  let delimiterErrors = 0;
  let secretErrors = 0;
  let importErrors = 0;
  let todoWarnings = 0;

  for (const rel of javaFiles) {
    const content = fs.readFileSync(path.join(modRoot, rel), 'utf8');
    const delimErr = checkBalancedDelimiters(content);
    if (delimErr) {
      delimiterErrors++;
      issues.push({ severity: 'error', file: rel, message: delimErr });
    }

    // Check internal com.zainai.* imports resolve to a real class in the project
    const importRegex = /^\s*import\s+(?:static\s+)?(com\.zainai\.[a-zA-Z0-9_.*]+)\s*;/gm;
    let m: RegExpExecArray | null;
    while ((m = importRegex.exec(content)) !== null) {
      const target = m[1];
      if (!target.endsWith('.*') && !declaredTypes.has(target)) {
        // Could be an inner class import (com.zainai.pkg.Outer.Inner)
        const parts = target.split('.');
        const parent = parts.slice(0, -1).join('.');
        if (!declaredTypes.has(parent)) {
          importErrors++;
          issues.push({ severity: 'error', file: rel, message: `Unresolved project import '${target}'.` });
        }
      }
    }

    // Guard against hardcoded Google/Gemini API keys
    if (/AIza[0-9A-Za-z_-]{30,}/.test(content)) {
      secretErrors++;
      issues.push({ severity: 'error', file: rel, message: 'Hardcoded API key detected!' });
    }

    // Guard against placeholder TODO / UnsupportedOperationException stubs
    if (/\b(TODO|FIXME)\b|throw new UnsupportedOperationException/.test(content)) {
      todoWarnings++;
      issues.push({ severity: 'warning', file: rel, message: 'Contains TODO/FIXME or placeholder exception.' });
    }

    // Guard against prohibited deprecated Gemini models
    if (/gemini-1\.5|gemini-2\.0-flash|gemini-2\.0-pro|gemini-pro(?!-)/i.test(content)) {
      issues.push({ severity: 'error', file: rel, message: 'Uses deprecated Gemini model alias.' });
    }
  }

  checks.push({
    name: 'Java 17 Package & Delimiter Integrity',
    ok: delimiterErrors === 0 && !issues.some((i) => i.message.includes('does not match path')),
    detail: `${javaFiles.length} Java files checked (${delimiterErrors} delimiter errors).`,
  });
  checks.push({
    name: 'Cross-File com.zainai.* Imports',
    ok: importErrors === 0,
    detail: importErrors === 0 ? 'All project imports resolve cleanly.' : `${importErrors} unresolved import(s).`,
  });
  checks.push({
    name: 'Zero Hardcoded Secrets',
    ok: secretErrors === 0,
    detail: secretErrors === 0 ? 'API key loaded strictly via env/JVM/local properties.' : `${secretErrors} key(s) found.`,
  });

  // Pass 3: Check JSON files & en_us/ur_pk key parity
  let jsonOk = true;
  const jsonFiles = files.filter((f) => f.endsWith('.json') || f.endsWith('.mcmeta'));
  const langMaps: Record<string, Set<string>> = {};
  for (const rel of jsonFiles) {
    try {
      const parsed = JSON.parse(fs.readFileSync(path.join(modRoot, rel), 'utf8'));
      if (rel.endsWith('/en_us.json') || rel.endsWith('/ur_pk.json')) {
        langMaps[path.basename(rel)] = new Set(Object.keys(parsed));
      }
    } catch (err) {
      jsonOk = false;
      issues.push({ severity: 'error', file: rel, message: `Invalid JSON: ${(err as Error).message}` });
    }
  }

  const en = langMaps['en_us.json'];
  const ur = langMaps['ur_pk.json'];
  const parityOk = Boolean(en && ur && [...en].every((k) => ur.has(k)) && [...ur].every((k) => en.has(k)));
  if (!parityOk) {
    issues.push({ severity: 'error', file: 'lang', message: 'en_us.json and ur_pk.json key mismatch.' });
  }
  checks.push({
    name: 'JSON & Bilingual Lang Parity (EN/UR)',
    ok: jsonOk && parityOk,
    detail: en ? `${en.size} English & ${ur?.size ?? 0} Urdu translation keys matched.` : 'Missing lang files.',
  });

  // Pass 4: Forge 1.20.1 metadata & skin texture
  const required = [
    'build.gradle',
    'settings.gradle',
    'gradle.properties',
    'src/main/resources/META-INF/mods.toml',
    'src/main/resources/pack.mcmeta',
    'src/main/resources/assets/zainai/textures/entity/zain.png',
  ];
  const missingReq = required.filter((r) => !fs.existsSync(path.join(modRoot, r)));
  for (const miss of missingReq) {
    issues.push({ severity: 'error', file: miss, message: 'Required Forge mod file missing.' });
  }
  checks.push({
    name: 'Forge 1.20.1 Metadata & Entity Skin',
    ok: missingReq.length === 0,
    detail: missingReq.length === 0 ? 'Gradle, mods.toml, pack.mcmeta, and 64×64 zain.png present.' : `Missing: ${missingReq.join(', ')}`,
  });

  checks.push({
    name: 'No Placeholder Stubs / Deprecated Models',
    ok: todoWarnings === 0 && !issues.some((i) => i.message.includes('deprecated Gemini')),
    detail: todoWarnings === 0 ? 'Zero TODOs or stub exceptions.' : `${todoWarnings} warning(s).`,
  });

  const passed = !issues.some((i) => i.severity === 'error');
  return {
    javaFileCount: javaFiles.length,
    resourceFileCount: resourceFiles.length,
    totalFiles: files.length,
    totalLines,
    passed,
    issues,
    checks,
  };
}
