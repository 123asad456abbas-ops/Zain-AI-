import { useEffect, useMemo, useState } from 'react';
import {
  CheckCircle2,
  AlertCircle,
  Download,
  FileCode2,
  FileText,
  FolderOpen,
  Image as ImageIcon,
  Search,
  Copy,
  Check,
  Terminal,
} from 'lucide-react';

interface ModFileEntry {
  path: string;
  size: number;
  binary: boolean;
}

interface ValidationCheck {
  name: string;
  ok: boolean;
  detail: string;
}

interface ModSummary {
  modId: string;
  name: string;
  minecraft: string;
  forge: string;
  java: string;
  files: ModFileEntry[];
  report: {
    javaFileCount: number;
    resourceFileCount: number;
    totalFiles: number;
    totalLines: number;
    passed: boolean;
    checks: ValidationCheck[];
    issues: { severity: 'error' | 'warning'; file: string; message: string }[];
  };
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  return `${(bytes / 1024).toFixed(1)} KB`;
}

function groupByFolder(files: ModFileEntry[]): Record<string, ModFileEntry[]> {
  const groups: Record<string, ModFileEntry[]> = {};
  for (const f of files) {
    let key = 'Project Root';
    if (f.path.includes('/java/com/zainai/')) {
      const sub = f.path.split('/java/com/zainai/')[1];
      const parts = sub.split('/');
      key = parts.length > 1 ? `com.zainai.${parts.slice(0, -1).join('.')}` : 'com.zainai';
    } else if (f.path.startsWith('src/main/resources/')) {
      key = 'Resources & Assets';
    }
    if (!groups[key]) groups[key] = [];
    groups[key].push(f);
  }
  return groups;
}

export default function App() {
  const [summary, setSummary] = useState<ModSummary | null>(null);
  const [selectedPath, setSelectedPath] = useState<string>('src/main/java/com/zainai/ZainAiMod.java');
  const [fileContent, setFileContent] = useState<string>('');
  const [loadingFile, setLoadingFile] = useState<boolean>(false);
  const [query, setQuery] = useState<string>('');
  const [copied, setCopied] = useState<boolean>(false);
  const [error, setError] = useState<string>('');

  useEffect(() => {
    fetch('/api/mod/summary')
      .then((res) => {
        if (!res.ok) throw new Error(`Failed to load mod project (${res.status})`);
        return res.json();
      })
      .then((data: ModSummary) => {
        setSummary(data);
        if (data.files.some((f) => f.path === 'src/main/java/com/zainai/ZainAiMod.java')) {
          setSelectedPath('src/main/java/com/zainai/ZainAiMod.java');
        } else if (data.files[0]) {
          setSelectedPath(data.files[0].path);
        }
      })
      .catch((err) => setError((err as Error).message));
  }, []);

  const selectedEntry = useMemo(
    () => summary?.files.find((f) => f.path === selectedPath) ?? null,
    [summary, selectedPath],
  );

  useEffect(() => {
    if (!selectedEntry || selectedEntry.binary) {
      setFileContent('');
      return;
    }
    setLoadingFile(true);
    fetch(`/api/mod/file?path=${encodeURIComponent(selectedEntry.path)}`)
      .then((res) => res.json())
      .then((data) => setFileContent(data.content ?? ''))
      .catch(() => setFileContent(''))
      .finally(() => setLoadingFile(false));
  }, [selectedEntry]);

  const filteredGroups = useMemo(() => {
    if (!summary) return {};
    const q = query.trim().toLowerCase();
    const list = q ? summary.files.filter((f) => f.path.toLowerCase().includes(q)) : summary.files;
    return groupByFolder(list);
  }, [summary, query]);

  const handleCopy = () => {
    if (!fileContent) return;
    navigator.clipboard.writeText(fileContent).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    });
  };

  if (error) {
    return (
      <main className="min-h-screen flex items-center justify-center p-6 bg-[#0e1116] text-[#e6edf3]">
        <div className="max-w-md border border-[#30363d] bg-[#161b22] rounded-md p-5">
          <div className="flex items-center gap-2 text-red-400 font-medium mb-2">
            <AlertCircle className="w-4 h-4" />
            Unable to inspect mod source
          </div>
          <p className="text-sm text-[#8b949e]">{error}</p>
        </div>
      </main>
    );
  }

  return (
    <div className="min-h-screen lg:h-screen lg:overflow-hidden flex flex-col bg-[#0e1116] text-[#e6edf3]">
      {/* Compact Header */}
      <header className="border-b border-[#21262d] bg-[#161b22] px-5 py-3 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="w-8 h-8 rounded bg-[#1f6feb]/15 border border-[#1f6feb]/40 flex items-center justify-center text-[#58a6ff] font-bold text-sm">
            ZA
          </div>
          <div>
            <h1 className="text-sm font-semibold tracking-tight text-[#f0f6fc] flex items-center gap-2">
              Zain AI
              <span className="text-xs font-normal text-[#8b949e]">
                Forge 1.20.1 · Java 17 · Standalone Mod Source
              </span>
            </h1>
            <p className="text-xs text-[#8b949e]">
              {summary
                ? `${summary.report.javaFileCount} Java classes · ${summary.report.resourceFileCount} resources · ${summary.report.totalLines.toLocaleString()} lines`
                : 'Loading mod source tree...'}
            </p>
          </div>
        </div>

        <a
          href="/api/mod/download"
          className="inline-flex items-center gap-2 px-3.5 py-2 rounded-md bg-[#238636] hover:bg-[#2ea043] text-white text-xs font-medium transition-colors"
        >
          <Download className="w-3.5 h-3.5" />
          Download Forge Mod (.zip)
        </a>
      </header>

      {/* Main Split Workspace */}
      <div className="flex-1 flex flex-col lg:flex-row min-h-0">
        {/* Left Sidebar: File Tree + Integrity Checks */}
        <aside className="w-full lg:w-80 shrink-0 border-b lg:border-b-0 lg:border-r border-[#21262d] bg-[#0d1117] flex flex-col max-h-[420px] lg:max-h-none lg:min-h-0">
          <div className="p-3 border-b border-[#21262d]">
            <label className="relative block">
              <span className="sr-only">Filter mod files</span>
              <Search className="w-3.5 h-3.5 text-[#6e7681] absolute left-2.5 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Filter Java & resource files..."
                className="w-full bg-[#161b22] border border-[#30363d] rounded px-8 py-1.5 text-xs text-[#e6edf3] placeholder-[#6e7681] focus:outline-none focus:border-[#58a6ff]"
              />
            </label>
          </div>

          <nav aria-label="Mod source files" className="flex-1 overflow-y-auto px-2 py-2 space-y-3">
            {Object.entries(filteredGroups).map(([groupName, entries]) => (
              <div key={groupName}>
                <div className="px-2 py-1 text-[11px] font-medium text-[#8b949e] flex items-center gap-1.5">
                  <FolderOpen className="w-3 h-3 text-[#6e7681]" />
                  {groupName}
                </div>
                <div className="mt-0.5 space-y-0.5">
                  {entries.map((entry) => {
                    const active = entry.path === selectedPath;
                    const label = entry.path.split('/').pop() ?? entry.path;
                    const Icon = entry.binary
                      ? ImageIcon
                      : entry.path.endsWith('.java')
                        ? FileCode2
                        : FileText;
                    return (
                      <button
                        key={entry.path}
                        type="button"
                        onClick={() => setSelectedPath(entry.path)}
                        className={`w-full text-left px-2 py-1.5 rounded text-xs flex items-center justify-between gap-2 transition-colors ${
                          active
                            ? 'bg-[#1f6feb]/20 text-[#58a6ff]'
                            : 'text-[#c9d1d9] hover:bg-[#161b22]'
                        }`}
                      >
                        <span className="flex items-center gap-2 truncate">
                          <Icon className="w-3.5 h-3.5 shrink-0 opacity-75" />
                          <span className="truncate">{label}</span>
                        </span>
                        <span className="text-[10px] text-[#6e7681] shrink-0">
                          {formatBytes(entry.size)}
                        </span>
                      </button>
                    );
                  })}
                </div>
              </div>
            ))}
          </nav>

          {/* Compact Static Verification Summary */}
          {summary && (
            <section className="border-t border-[#21262d] p-3 bg-[#161b22]/60 space-y-2">
              <div className="flex items-center justify-between text-xs font-medium">
                <span className="text-[#c9d1d9]">Static Source Checks</span>
                <span className={summary.report.passed ? 'text-[#3fb950]' : 'text-red-400'}>
                  {summary.report.passed ? 'Passed' : 'Issues Found'}
                </span>
              </div>
              <ul className="space-y-1.5">
                {summary.report.checks.map((c) => (
                  <li key={c.name} className="text-[11px] flex items-start gap-1.5 text-[#8b949e]">
                    {c.ok ? (
                      <CheckCircle2 className="w-3.5 h-3.5 text-[#3fb950] shrink-0 mt-0.5" />
                    ) : (
                      <AlertCircle className="w-3.5 h-3.5 text-red-400 shrink-0 mt-0.5" />
                    )}
                    <span>
                      <strong className="text-[#c9d1d9] font-medium">{c.name}:</strong> {c.detail}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}
        </aside>

        {/* Right Pane: Real Source Code Viewer + Local Build Steps */}
        <main className="flex-1 flex flex-col min-w-0">
          <div className="border-b border-[#21262d] bg-[#161b22] px-4 py-2 flex items-center justify-between gap-2">
            <div className="text-xs font-mono text-[#c9d1d9] truncate">
              mod/zain-ai/{selectedPath}
            </div>
            {selectedEntry && !selectedEntry.binary && (
              <button
                type="button"
                onClick={handleCopy}
                className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded border border-[#30363d] bg-[#21262d] hover:bg-[#30363d] text-xs text-[#c9d1d9] transition-colors shrink-0"
              >
                {copied ? <Check className="w-3 h-3 text-[#3fb950]" /> : <Copy className="w-3 h-3" />}
                {copied ? 'Copied' : 'Copy'}
              </button>
            )}
          </div>

          <div className="flex-1 overflow-auto bg-[#0e1116] p-4 min-h-0">
            {selectedEntry?.binary ? (
              <div className="h-full flex flex-col items-center justify-center gap-4">
                <div className="border border-[#30363d] bg-[#161b22] p-6 rounded-md">
                  <img
                    src={`/api/mod/file?path=${encodeURIComponent(selectedEntry.path)}`}
                    alt="Zain 64x64 Minecraft entity skin texture"
                    className="w-64 h-64 [image-rendering:pixelated]"
                  />
                </div>
                <p className="text-xs text-[#8b949e]">
                  64×64 Minecraft entity skin texture ({formatBytes(selectedEntry.size)})
                </p>
              </div>
            ) : loadingFile ? (
              <p className="text-xs text-[#8b949e]">Loading source file...</p>
            ) : (
              <pre className="text-xs leading-5 text-[#d1d7e0] overflow-x-auto">
                <code>
                  {fileContent.split('\n').map((line, idx) => (
                    <div key={idx} className="flex hover:bg-[#161b22]/70">
                      <span className="select-none w-10 pr-3 text-right text-[#484f58] shrink-0">
                        {idx + 1}
                      </span>
                      <span className="whitespace-pre">{line}</span>
                    </div>
                  ))}
                </code>
              </pre>
            )}
          </div>

          {/* Honest Local Gradle Build Instructions Footer */}
          <footer className="border-t border-[#21262d] bg-[#161b22] px-4 py-2.5 flex flex-wrap items-center justify-between gap-2 text-[11px] text-[#8b949e]">
            <div className="flex items-center gap-2">
              <Terminal className="w-3.5 h-3.5 text-[#58a6ff] shrink-0" />
              <span>
                JDK 17 &amp; ForgeGradle aren&apos;t installed in this web container. Download the ZIP and run{' '}
                <code className="text-[#c9d1d9] bg-[#0d1117] px-1.5 py-0.5 rounded">
                  gradle wrapper --gradle-version 8.5 &amp;&amp; ./gradlew build
                </code>{' '}
                locally to produce <code className="text-[#c9d1d9]">zainai-1.20.1-1.0.0.jar</code>.
              </span>
            </div>
          </footer>
        </main>
      </div>
    </div>
  );
}
