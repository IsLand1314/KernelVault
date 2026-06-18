import { TelemetryMiniGauge } from './TelemetryMiniGauge';
import { useTheme } from './ThemeContext';

export type HealthStatus = 'NORMAL' | 'WARM' | 'THROTTLED' | 'UNKNOWN';

interface KernelHealthCardProps {
  status: HealthStatus;
  cpu: number | null;
  ram: number | null;
  ramMax: number;
  temp: number | null;
  queue: number;
  threads: number;
  backend: string;
  currentPath: string | null;
  scanning: boolean;
  indexedCount?: number;
  indexedTotal?: number;
  thermalMessage?: string;
}

function cpuTone(cpu: number | null): 'safe' | 'warn' | 'danger' | 'neutral' {
  if (cpu === null) return 'neutral';
  if (cpu >= 70) return 'danger';
  if (cpu >= 50) return 'warn';
  return 'safe';
}

function ramTone(ram: number | null, max: number): 'safe' | 'warn' | 'danger' | 'neutral' {
  if (ram === null) return 'neutral';
  const pct = (ram / max) * 100;
  if (pct >= 80) return 'danger';
  if (pct >= 60) return 'warn';
  return 'safe';
}

function tempTone(temp: number | null): 'safe' | 'warn' | 'danger' | 'neutral' {
  if (temp === null) return 'neutral';
  if (temp >= 47) return 'danger';
  if (temp >= 42) return 'warn';
  return 'safe';
}

export function KernelHealthCard({
  status,
  cpu,
  ram,
  ramMax,
  temp,
  queue,
  threads,
  backend,
  scanning,
  indexedCount,
  indexedTotal,
  thermalMessage,
}: KernelHealthCardProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';

  const STATUS_COLOR: Record<HealthStatus, string> = {
    NORMAL:   t.accentSafe,
    WARM:     t.accentWarn,
    THROTTLED: t.accentDanger,
    UNKNOWN:  t.accentInfo,
  };

  const statusColor = STATUS_COLOR[status];
  const cpuPct  = cpu ?? 0;
  const ramPct  = ram !== null ? Math.round((ram / ramMax) * 100) : 0;
  const isNormal = status === 'NORMAL';

  return (
    <div style={{
      background: t.bgPanel,
      border: `1px solid ${isNormal ? t.lineSubtle : `${statusColor}18`}`,
      borderRadius: 12,
      overflow: 'hidden',
    }}>
      {/* Header */}
      <div style={{
        padding: '10px 14px 9px',
        borderBottom: `1px solid ${t.lineDivider}`,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
      }}>
        <span style={{
          color: t.textMuted,
          fontSize: 9,
          fontFamily: 'JetBrains Mono, monospace',
          fontWeight: 700,
          letterSpacing: '0.12em',
          textTransform: 'uppercase',
        }}>
          KERNEL HEALTH
        </span>
        <div style={{ display: 'flex', alignItems: 'center', gap: 5 }}>
          <div style={{
            width: 5, height: 5, borderRadius: '50%',
            background: statusColor,
            boxShadow: isLight ? 'none' : `0 0 4px ${statusColor}`,
          }} />
          <span style={{
            color: statusColor,
            fontSize: 9,
            fontFamily: 'JetBrains Mono, monospace',
            fontWeight: 700,
            letterSpacing: '0.08em',
          }}>
            {status}
          </span>
        </div>
      </div>

      <div style={{ padding: '10px 14px 12px', display: 'flex', flexDirection: 'column', gap: 8 }}>
        {/* Thermal message */}
        {thermalMessage && (
          <div style={{
            background: status === 'THROTTLED' ? `${t.accentDanger}06` : `${t.accentWarn}06`,
            border: `1px solid ${status === 'THROTTLED' ? `${t.accentDanger}18` : `${t.accentWarn}18`}`,
            borderRadius: 7,
            padding: '7px 10px',
            display: 'flex',
            alignItems: 'center',
            gap: 7,
          }}>
            <div style={{
              width: 4, height: 4, borderRadius: '50%',
              background: statusColor,
              boxShadow: isLight ? 'none' : `0 0 4px ${statusColor}`,
              flexShrink: 0,
            }} />
            <span style={{ color: statusColor, fontSize: 11, lineHeight: 1.3 }}>
              {thermalMessage}
            </span>
          </div>
        )}

        {/* CPU / RAM / TEMP gauges */}
        <div style={{ display: 'flex', gap: 6 }}>
          <TelemetryMiniGauge
            label="CPU"
            value={cpu !== null ? `${cpu}%` : '--'}
            progress={cpuPct}
            tone={cpuTone(cpu)}
            unavailable={cpu === null}
          />
          <TelemetryMiniGauge
            label="RAM"
            value={ram !== null ? `${ram} MB` : '--'}
            detail={ram !== null ? `${ramPct}%` : undefined}
            progress={ramPct}
            tone={ramTone(ram, ramMax)}
            unavailable={ram === null}
          />
          <TelemetryMiniGauge
            label="TEMP"
            value={temp !== null ? `${temp}°C` : '--'}
            detail={temp !== null ? (temp >= 47 ? 'critical' : temp >= 42 ? 'warm' : 'ok') : undefined}
            tone={tempTone(temp)}
            unavailable={temp === null}
          />
        </div>

        {/* Task row: Queue / Threads / Backend */}
        <div style={{
          display: 'flex',
          background: t.bgTerminal,
          border: `1px solid ${t.lineDivider}`,
          borderRadius: 7,
          overflow: 'hidden',
        }}>
          {[
            { label: 'Queue',   value: String(queue) },
            { label: 'Threads', value: String(threads) },
            { label: 'Backend', value: backend, wide: true },
          ].map((item, i) => (
            <div
              key={item.label}
              style={{
                flex: item.wide ? 2 : 1,
                padding: '7px 10px',
                borderRight: i < 2 ? `1px solid ${t.lineDivider}` : 'none',
              }}
            >
              <div style={{
                color: t.textMuted,
                fontSize: 8,
                fontFamily: 'JetBrains Mono, monospace',
                fontWeight: 600,
                letterSpacing: '0.08em',
                textTransform: 'uppercase',
                marginBottom: 3,
              }}>
                {item.label}
              </div>
              <div style={{
                color: t.textSecondary,
                fontSize: 11,
                fontFamily: 'JetBrains Mono, monospace',
                overflow: 'hidden',
                textOverflow: 'ellipsis',
                whiteSpace: 'nowrap',
              }}>
                {item.value}
              </div>
            </div>
          ))}
        </div>

        {/* Indexing progress bar */}
        {scanning && indexedCount !== undefined && indexedTotal !== undefined && (
          <div>
            <div style={{
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'center',
              marginBottom: 4,
            }}>
              <span style={{
                color: t.textMuted,
                fontSize: 8,
                fontFamily: 'JetBrains Mono, monospace',
                fontWeight: 600,
                letterSpacing: '0.08em',
                textTransform: 'uppercase',
              }}>
                INDEXING
              </span>
              <span style={{
                color: t.accentSafe,
                fontSize: 10,
                fontFamily: 'JetBrains Mono, monospace',
                fontWeight: 700,
              }}>
                {indexedCount} / {indexedTotal}
              </span>
            </div>
            <div style={{ height: 2, background: t.lineDivider, borderRadius: 1, overflow: 'hidden' }}>
              <div style={{
                height: '100%',
                width: `${Math.min(100, (indexedCount / indexedTotal) * 100)}%`,
                background: t.accentSafe,
                borderRadius: 1,
                transition: 'width 0.4s ease',
                boxShadow: isLight ? 'none' : `0 0 4px ${t.accentSafe}50`,
              }} />
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
