import { useState, useEffect, useRef } from 'react';
import { Cpu, ChevronRight, ArrowRight } from 'lucide-react';
import { motion, AnimatePresence } from 'motion/react';
import { RadarGlyph } from './RadarGlyph';
import { StatusPill } from './StatusPill';
import { KernelHealthCard } from './KernelHealthCard';
import type { HealthStatus } from './KernelHealthCard';
import { assets, stats, SCAN_LOGS } from './mockData';
import type { Asset } from './mockData';
import { useTheme } from './ThemeContext';

type HomePhase = 'idle' | 'scanning' | 'warm' | 'throttled';

interface LogEntry {
  thread: string;
  time: string;
  message: string;
}

interface HomeTabProps {
  onSelectAsset: (asset: Asset) => void;
  onGoToGuard: () => void;
}

interface Telemetry {
  cpu: number | null;
  ram: number | null;
  temp: number | null;
  queue: number;
  threads: number;
  backend: string;
}

const IDLE_TELEM: Telemetry = {
  cpu: 16, ram: 382, temp: 36, queue: 0, threads: 2, backend: 'CPU / SME2',
};
const THROTTLED_TELEM: Telemetry = {
  cpu: 18, ram: 521, temp: 48, queue: 1, threads: 1, backend: 'CPU (paused)',
};

function jitter(base: number, range: number): number {
  return base + Math.round((Math.random() - 0.5) * range * 2);
}
function scanTelemetry(): Telemetry {
  return { cpu: jitter(52, 13), ram: jitter(600, 32), temp: 39, queue: jitter(11, 4), threads: 4, backend: 'CPU / SME2' };
}
function warmTelemetry(): Telemetry {
  return { cpu: jitter(43, 9), ram: jitter(560, 20), temp: 44, queue: jitter(4, 2), threads: 3, backend: 'CPU (throttled)' };
}

function phaseToHealthStatus(phase: HomePhase): HealthStatus {
  if (phase === 'idle') return 'NORMAL';
  if (phase === 'scanning') return 'NORMAL';
  if (phase === 'warm') return 'WARM';
  return 'THROTTLED';
}

function phaseToGlyphState(phase: HomePhase): 'idle' | 'active' | 'warning' | 'danger' {
  if (phase === 'idle') return 'idle';
  if (phase === 'scanning') return 'active';
  if (phase === 'warm') return 'warning';
  return 'danger';
}

function nowTimestamp(): string {
  const d = new Date();
  return `${d.getHours().toString().padStart(2, '0')}:${d.getMinutes().toString().padStart(2, '0')}:${d.getSeconds().toString().padStart(2, '0')}`;
}

const THREADS = ['T01', 'T02', 'T03', 'T04'];

// Metric card
function MetricCard({ label, value, valueColor }: { label: string; value: string | number; valueColor: string }) {
  const { t } = useTheme();
  return (
    <div style={{
      background: t.bgPanel,
      border: `1px solid ${t.lineSubtle}`,
      borderRadius: 10,
      padding: '10px 8px',
      flex: 1,
    }}>
      <div style={{ color: t.textMuted, fontSize: 8, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase', marginBottom: 5 }}>
        {label}
      </div>
      <div style={{ color: valueColor, fontSize: 18, fontWeight: 700, lineHeight: 1, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '-0.02em' }}>
        {value}
      </div>
    </div>
  );
}

// Scan status card with smooth progress bar
function ScanStatusCard({ phase, indexedCount, indexedTotal, currentFile, ioRate, onPause }: {
  phase: HomePhase;
  indexedCount: number;
  indexedTotal: number;
  currentFile: string | null;
  ioRate: number;
  onPause: () => void;
}) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';
  const isThrottled = phase === 'throttled';
  const isWarm = phase === 'warm';
  const accentColor = isThrottled ? t.accentDanger : isWarm ? t.accentWarn : t.accentScan;
  const statusLabel = isThrottled ? '暂停冷却中' : isWarm ? '降速扫描中' : '扫描进行中';
  const progressPct = Math.min(100, Math.round((indexedCount / indexedTotal) * 100));

  return (
    <div style={{
      background: t.bgPanel,
      border: `1px solid ${accentColor}28`,
      borderLeft: `2px solid ${accentColor}`,
      borderRadius: 12,
      padding: '11px 13px',
      marginBottom: 10,
    }}>
      {/* Status row */}
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 10 }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 7 }}>
          {!isThrottled && (
            <motion.div
              animate={{ opacity: [1, 0.2, 1] }}
              transition={{ duration: 1.4, repeat: Infinity, ease: 'easeInOut' }}
              style={{ width: 7, height: 7, borderRadius: '50%', background: accentColor, flexShrink: 0 }}
            />
          )}
          <span style={{ color: accentColor, fontSize: 12, fontWeight: 600 }}>
            {statusLabel}
          </span>
        </div>
        {!isThrottled ? (
          <button
            onClick={onPause}
            style={{
              background: 'none',
              border: `1px solid ${t.lineSubtle}`,
              borderRadius: 8,
              padding: '3px 10px',
              color: t.textSecondary,
              fontSize: 11, fontWeight: 500,
              cursor: 'pointer',
            }}
          >
            暂停
          </button>
        ) : (
          <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.04em' }}>
            AUTO RESUME
          </span>
        )}
      </div>

      {/* Progress */}
      <div style={{ marginBottom: 6 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 4 }}>
          <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace' }}>
            {indexedCount} / {indexedTotal}
          </span>
          {!isThrottled && ioRate > 0 && (
            <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace' }}>
              {ioRate.toFixed(1)} MB/s
            </span>
          )}
        </div>
        <div style={{ height: 3, background: t.lineDivider, borderRadius: 2, overflow: 'hidden' }}>
          <motion.div
            animate={{ width: `${progressPct}%` }}
            transition={{ duration: 0.5 }}
            style={{
              height: '100%',
              background: accentColor,
              borderRadius: 2,
              boxShadow: isLight ? 'none' : `0 0 5px ${accentColor}50`,
            }}
          />
        </div>
      </div>

      {/* Current file */}
      {currentFile && !isThrottled && (
        <div style={{
          color: t.textMuted,
          fontSize: 9,
          fontFamily: 'JetBrains Mono, monospace',
          overflow: 'hidden',
          textOverflow: 'ellipsis',
          whiteSpace: 'nowrap',
          opacity: 0.7,
        }}>
          ▶ {currentFile}
        </div>
      )}
      {isThrottled && (
        <div style={{ color: t.accentDanger, fontSize: 10, opacity: isLight ? 0.8 : 0.5 }}>
          设备偏热 — 冷却后自动继续
        </div>
      )}
    </div>
  );
}

// Log panel — compact, max 3 lines collapsed
function ScanLogPanel({
  entries, totalCount, expanded, onToggle,
}: {
  entries: LogEntry[];
  totalCount: number;
  expanded: boolean;
  onToggle: () => void;
}) {
  const { t } = useTheme();
  if (totalCount === 0) return null;
  return (
    <div style={{
      background: t.bgTerminal,
      border: `1px solid ${t.lineSubtle}`,
      borderRadius: 10,
      marginBottom: 10,
      overflow: 'hidden',
    }}>
      <div style={{
        padding: '7px 12px',
        borderBottom: `1px solid ${t.lineDivider}`,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
      }}>
        <span style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase' }}>
          SCAN LOG
        </span>
        <button
          onClick={onToggle}
          style={{
            background: 'none', border: 'none', padding: 0, cursor: 'pointer',
            color: t.textMuted, fontSize: 10,
            fontFamily: 'JetBrains Mono, monospace',
          }}
        >
          {totalCount} 个事件 · {expanded ? '收起 ▲' : '查看日志 ▸'}
        </button>
      </div>
      <div style={{ padding: '4px 0' }}>
        {entries.map((entry, i) => {
          const isError = entry.message.toLowerCase().includes('high') || entry.message.toLowerCase().includes('risk');
          const isComplete = entry.message.includes('complete');
          const msgColor = isError ? t.accentWarn : isComplete ? t.accentSafe : t.textMuted;
          return (
            <div key={i} style={{
              padding: '2px 12px',
              fontSize: 9,
              lineHeight: 1.7,
              overflow: 'hidden',
              textOverflow: 'ellipsis',
              whiteSpace: 'nowrap',
              fontFamily: 'JetBrains Mono, monospace',
            }}>
              <span style={{ color: t.textMuted, opacity: 0.45 }}>{entry.thread} {entry.time} </span>
              <span style={{ color: msgColor }}>{entry.message}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}

// Compact risk summary during scanning
function ScanRiskSummary({ count, onView }: { count: number; onView: () => void }) {
  const { t } = useTheme();
  if (count === 0) return null;
  return (
    <div style={{
      background: `${t.accentDanger}06`,
      border: `1px solid ${t.accentDanger}25`,
      borderLeft: `2px solid ${t.accentDanger}`,
      borderRadius: 10,
      padding: '10px 12px',
      marginBottom: 4,
      display: 'flex',
      alignItems: 'center',
      justifyContent: 'space-between',
    }}>
      <div>
        <div style={{ color: t.accentDanger, fontSize: 12, fontWeight: 600, marginBottom: 2 }}>
          {count} 个高风险资产
        </div>
        <div style={{ color: t.textMuted, fontSize: 10 }}>
          扫描结束后进入防线逐项审计
        </div>
      </div>
      <button
        onClick={onView}
        style={{
          background: 'none',
          border: `1px solid ${t.accentDanger}30`,
          borderRadius: 7,
          padding: '4px 10px',
          color: t.accentDanger,
          fontSize: 10, fontWeight: 600,
          cursor: 'pointer',
          flexShrink: 0,
          marginLeft: 8,
        }}
      >
        查看
      </button>
    </div>
  );
}

// High-risk mini card for idle preview
function HighRiskMiniCard({ asset, onClick }: { asset: Asset; onClick: () => void }) {
  const { t } = useTheme();
  return (
    <div onClick={onClick} style={{
      background: t.bgPanel,
      border: `1px solid ${t.lineSubtle}`,
      borderLeft: `2px solid ${t.accentDanger}`,
      borderRadius: 10,
      padding: '9px 11px',
      cursor: 'pointer',
      display: 'flex',
      alignItems: 'center',
      justifyContent: 'space-between',
      gap: 10,
    }}>
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ color: t.textPrimary, fontSize: 12, fontWeight: 600, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', marginBottom: 2 }}>
          {asset.filename}
        </div>
        <div style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
          {asset.path}
        </div>
      </div>
      <span style={{ color: t.accentDanger, fontSize: 9, border: `1px solid ${t.accentDanger}30`, padding: '1px 6px', borderRadius: 4, flexShrink: 0, fontFamily: 'JetBrains Mono, monospace', fontWeight: 700 }}>
        HIGH
      </span>
    </div>
  );
}

export function HomeTab({ onSelectAsset, onGoToGuard }: HomeTabProps) {
  const { t } = useTheme();
  const [phase, setPhase] = useState<HomePhase>('idle');
  const [telemetry, setTelemetry] = useState<Telemetry>(IDLE_TELEM);
  const [scanLogs, setScanLogs] = useState<LogEntry[]>([]);
  const [logIndex, setLogIndex] = useState(0);
  const [showModelPath, setShowModelPath] = useState(false);
  const [indexed] = useState(stats.total);
  const [indexedCount, setIndexedCount] = useState(0);
  const [currentFile, setCurrentFile] = useState<string | null>(null);
  const [showFullLog, setShowFullLog] = useState(false);
  const [ioRate, setIoRate] = useState(0);
  const throttleTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  const scanning = phase === 'scanning' || phase === 'warm';
  const INDEXED_TOTAL = 40;

  useEffect(() => {
    if (phase !== 'scanning' && phase !== 'warm') return;
    if (logIndex >= SCAN_LOGS.length) {
      const tid = setTimeout(() => {
        setPhase('idle');
        setTelemetry(IDLE_TELEM);
        setCurrentFile(null);
        setIoRate(0);
      }, 800);
      return () => clearTimeout(tid);
    }

    const delay = phase === 'warm' ? 1000 : 600;
    const timer = setTimeout(() => {
      const log = SCAN_LOGS[logIndex];
      const entry: LogEntry = {
        thread: THREADS[logIndex % 4],
        time: nowTimestamp(),
        message: log,
      };
      setScanLogs(prev => [...prev, entry]);
      setLogIndex(i => i + 1);

      if (log.startsWith('Processing')) {
        setCurrentFile(log.replace('Processing ', ''));
        setIndexedCount(c => Math.min(INDEXED_TOTAL, c + 1));
      }

      if (phase === 'scanning') {
        setIoRate(parseFloat((40 + Math.random() * 15).toFixed(1)));
        setTelemetry(scanTelemetry());
      } else if (phase === 'warm') {
        setIoRate(parseFloat((22 + Math.random() * 10).toFixed(1)));
        setTelemetry(warmTelemetry());
      }

      if (logIndex === 5 && phase === 'scanning') {
        setPhase('warm');
      } else if (logIndex === 7 && phase === 'warm') {
        setPhase('throttled');
        setTelemetry(THROTTLED_TELEM);
        setCurrentFile(null);
        setIoRate(0);
        throttleTimerRef.current = setTimeout(() => {
          setPhase('idle');
          setTelemetry(IDLE_TELEM);
        }, 3000);
        return;
      }
    }, delay);

    return () => clearTimeout(timer);
  }, [phase, logIndex]);

  useEffect(() => {
    return () => { if (throttleTimerRef.current) clearTimeout(throttleTimerRef.current); };
  }, []);

  function startScan() {
    setScanLogs([]);
    setLogIndex(0);
    setIndexedCount(0);
    setCurrentFile(null);
    setShowFullLog(false);
    setPhase('scanning');
    setTelemetry(scanTelemetry());
    setIoRate(parseFloat((40 + Math.random() * 15).toFixed(1)));
  }

  function pauseScan() {
    if (throttleTimerRef.current) clearTimeout(throttleTimerRef.current);
    setPhase('idle');
    setTelemetry(IDLE_TELEM);
    setCurrentFile(null);
    setIoRate(0);
  }

  const highRisk = assets.filter(a => a.risk === 'HIGH');
  const highRiskPreview = highRisk.slice(0, 2);
  const healthStatus = phaseToHealthStatus(phase);
  const glyphState = phaseToGlyphState(phase);

  const thermalMessage =
    phase === 'warm'      ? '设备偏热，已自动降速' :
    phase === 'throttled' ? '设备过热，扫描已暂停，冷却后自动继续' :
    undefined;

  const displayedLogs = showFullLog ? scanLogs : scanLogs.slice(-3);

  return (
    <div style={{ height: '100%', overflowY: 'auto', padding: '16px 14px 24px', background: t.bgKernel }}>

      {/* Hero: RadarGlyph + identity */}
      <div style={{
        background: t.bgPanel,
        border: `1px solid ${t.lineSubtle}`,
        borderRadius: 14,
        padding: '16px',
        marginBottom: 10,
        display: 'flex',
        gap: 14,
        alignItems: 'flex-start',
      }}>
        <div style={{ flexShrink: 0 }}>
          <RadarGlyph state={glyphState} size={100} />
        </div>

        <div style={{ flex: 1, minWidth: 0 }}>
          <div style={{
            color: t.textPrimary,
            fontSize: 14,
            fontWeight: 700,
            lineHeight: 1.2,
            marginBottom: 3,
          }}>
            KernelVault
          </div>
          <div style={{
            color: t.textMuted,
            fontSize: 9,
            fontFamily: 'JetBrains Mono, monospace',
            letterSpacing: '0.06em',
            marginBottom: 8,
          }}>
            {phase === 'idle'      && 'LOCAL · NO NETWORK'}
            {phase === 'scanning'  && 'SCANNING · PROCESSING'}
            {phase === 'warm'      && 'THERMAL GUARD · THROTTLED'}
            {phase === 'throttled' && 'PAUSED · COOLING DOWN'}
          </div>
          <StatusPill
            status={
              phase === 'throttled' ? 'error' :
              phase === 'warm' ? 'missing' :
              stats.modelStatus === 'ready' ? 'ready' : 'missing'
            }
            label={
              phase === 'throttled' ? 'THROTTLED' :
              phase === 'warm' ? 'WARM' :
              stats.modelStatus === 'ready' ? 'MNN·READY' : 'MNN·MISSING'
            }
            mono
          />
          <div
            style={{ marginTop: 6, cursor: 'pointer' }}
            onClick={() => setShowModelPath(v => !v)}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
              <span style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.04em' }}>
                {stats.modelName}
              </span>
              <ChevronRight size={9} color={t.textMuted} style={{ transform: showModelPath ? 'rotate(90deg)' : 'rotate(0deg)', transition: 'transform 0.2s' }} />
            </div>
            <AnimatePresence>
              {showModelPath && (
                <motion.div
                  initial={{ height: 0, opacity: 0 }}
                  animate={{ height: 'auto', opacity: 1 }}
                  exit={{ height: 0, opacity: 0 }}
                  style={{ overflow: 'hidden' }}
                >
                  <div style={{ color: t.textMuted, fontSize: 8, marginTop: 2, wordBreak: 'break-all', letterSpacing: '-0.01em', opacity: 0.6 }}>
                    {stats.modelPath}
                  </div>
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        </div>
      </div>

      {/* Metrics */}
      <div style={{ display: 'flex', gap: 5, marginBottom: 10 }}>
        <MetricCard label="INDEXED"  value={indexed}          valueColor={t.textPrimary} />
        <MetricCard label="HIGH"     value={stats.highRisk}   valueColor={t.accentDanger} />
        <MetricCard label="MED"      value={stats.mediumRisk}  valueColor={t.accentWarn} />
        <MetricCard label="LAST·SCN" value={stats.lastScan}   valueColor={t.accentInfo} />
      </div>

      {/* Action area */}
      <AnimatePresence mode="wait">
        {phase === 'idle' ? (
          <motion.div
            key="idle-actions"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            style={{ display: 'flex', gap: 8, marginBottom: 10 }}
          >
            <button
              onClick={startScan}
              style={{
                flex: 2, height: 44,
                background: t.accentScan,
                border: 'none', borderRadius: 12,
                color: t.bgKernel,
                fontSize: 13, fontWeight: 700,
                cursor: 'pointer',
                letterSpacing: '0.02em',
              }}
            >
              扫描本地媒体
            </button>
            <button style={{
              flex: 1, height: 44,
              background: t.bgPanel,
              border: `1px solid ${t.lineSubtle}`, borderRadius: 12,
              color: t.accentInfo, fontSize: 11, fontWeight: 500,
              cursor: 'pointer',
              display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 5,
            }}>
              <Cpu size={12} />
              CHECK MNN
            </button>
          </motion.div>
        ) : (
          <motion.div
            key="scan-status"
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
          >
            <ScanStatusCard
              phase={phase}
              indexedCount={indexedCount}
              indexedTotal={INDEXED_TOTAL}
              currentFile={currentFile}
              ioRate={ioRate}
              onPause={pauseScan}
            />
          </motion.div>
        )}
      </AnimatePresence>

      {/* Kernel Health */}
      <div style={{ marginBottom: 10 }}>
        <KernelHealthCard
          status={healthStatus}
          cpu={telemetry.cpu}
          ram={telemetry.ram}
          ramMax={1024}
          temp={telemetry.temp}
          queue={telemetry.queue}
          threads={telemetry.threads}
          backend={telemetry.backend}
          currentPath={null}
          scanning={scanning}
          indexedCount={scanning ? indexedCount : undefined}
          indexedTotal={scanning ? INDEXED_TOTAL : undefined}
          thermalMessage={thermalMessage}
        />
      </div>

      {/* Scan log */}
      <AnimatePresence>
        {scanLogs.length > 0 && (
          <motion.div
            initial={{ opacity: 0, height: 0 }}
            animate={{ opacity: 1, height: 'auto' }}
            exit={{ opacity: 0, height: 0 }}
            style={{ overflow: 'hidden' }}
          >
            <ScanLogPanel
              entries={displayedLogs}
              totalCount={scanLogs.length}
              expanded={showFullLog}
              onToggle={() => setShowFullLog(v => !v)}
            />
          </motion.div>
        )}
      </AnimatePresence>

      {/* Risk section */}
      <AnimatePresence mode="wait">
        {scanning ? (
          <motion.div key="scan-risk" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }}>
            <ScanRiskSummary count={highRisk.length} onView={onGoToGuard} />
          </motion.div>
        ) : (
          <motion.div key="idle-risk" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }}>
            <div style={{ marginBottom: 4 }}>
              <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 8 }}>
                <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase' }}>
                  高风险预览
                </span>
                <button
                  onClick={onGoToGuard}
                  style={{
                    background: 'none', border: 'none', cursor: 'pointer',
                    display: 'flex', alignItems: 'center', gap: 3,
                    color: t.accentDanger, fontSize: 11,
                    padding: 0,
                  }}
                >
                  {stats.highRisk} 个 · 进入防线
                  <ArrowRight size={11} />
                </button>
              </div>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
                {highRiskPreview.map(asset => (
                  <HighRiskMiniCard key={asset.id} asset={asset} onClick={() => onSelectAsset(asset)} />
                ))}
              </div>
              <button
                onClick={onGoToGuard}
                style={{
                  width: '100%', height: 40, marginTop: 8,
                  background: `${t.accentDanger}08`,
                  border: `1px solid ${t.accentDanger}20`,
                  borderRadius: 10,
                  color: t.accentDanger, fontSize: 12, fontWeight: 600, cursor: 'pointer',
                  display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 6,
                }}
              >
                进入防线 — 审计 {stats.highRisk} 个高风险资产
                <ArrowRight size={12} />
              </button>
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
