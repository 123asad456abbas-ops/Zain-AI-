import express from 'express';
import fs from 'node:fs';
import path from 'node:path';
import JSZip from 'jszip';
import { createServer as createViteServer } from 'vite';
import { validateModProject } from './src/lib/modValidator.ts';

const PORT = Number(process.env.PORT || 3000);
const MOD_ROOT = path.resolve(process.cwd(), 'mod/zain-ai');

function collectFiles(dir: string, base: string = dir): string[] {
  const out: string[] = [];
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...collectFiles(full, base));
    } else {
      out.push(path.relative(base, full).replaceAll('\\', '/'));
    }
  }
  return out.sort();
}

function isBinaryExt(relPath: string): boolean {
  return /\.(png|jpg|jpeg|gif|ico|jar|zip)$/i.test(relPath);
}

function safeResolveModFile(relPath: string): string | null {
  if (!relPath || relPath.includes('\0')) return null;
  const resolved = path.resolve(MOD_ROOT, relPath);
  if (!resolved.startsWith(MOD_ROOT + path.sep)) return null;
  return fs.existsSync(resolved) && fs.statSync(resolved).isFile() ? resolved : null;
}

async function startServer() {
  const app = express();
  app.use(express.json());

  app.get('/api/mod/summary', (_req, res) => {
    try {
      const files = collectFiles(MOD_ROOT).map((rel) => {
        const full = path.join(MOD_ROOT, rel);
        const stat = fs.statSync(full);
        return {
          path: rel,
          size: stat.size,
          binary: isBinaryExt(rel),
        };
      });
      const report = validateModProject(MOD_ROOT);
      res.json({
        modId: 'zainai',
        name: 'Zain AI',
        minecraft: '1.20.1',
        forge: '47.3.0',
        java: '17',
        files,
        report,
      });
    } catch (err) {
      res.status(500).json({ error: (err as Error).message });
    }
  });

  app.get('/api/mod/file', (req, res) => {
    const rel = String(req.query.path || '');
    const full = safeResolveModFile(rel);
    if (!full) {
      res.status(404).json({ error: 'File not found' });
      return;
    }
    if (isBinaryExt(rel)) {
      res.sendFile(full);
      return;
    }
    res.json({
      path: rel,
      content: fs.readFileSync(full, 'utf8'),
    });
  });

  app.get('/api/mod/download', async (_req, res) => {
    try {
      const zip = new JSZip();
      const folder = zip.folder('zain-ai');
      if (!folder) {
        res.status(500).json({ error: 'Failed to initialize ZIP archive' });
        return;
      }
      for (const rel of collectFiles(MOD_ROOT)) {
        const full = path.join(MOD_ROOT, rel);
        folder.file(rel, fs.readFileSync(full));
      }
      const buffer = await zip.generateAsync({ type: 'nodebuffer', compression: 'DEFLATE' });
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader('Content-Disposition', 'attachment; filename="zain-ai-forge-1.20.1.zip"');
      res.setHeader('Content-Length', String(buffer.length));
      res.send(buffer);
    } catch (err) {
      res.status(500).json({ error: (err as Error).message });
    }
  });

  if (process.env.NODE_ENV !== 'production') {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.resolve(process.cwd(), 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`Zain AI Forge 1.20.1 mod bundle server running on http://localhost:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error(err);
  process.exit(1);
});
