import { motion } from "motion/react";
import { useTheme } from "./ThemeContext";

interface RadarGlyphProps {
  state?: 'idle' | 'active' | 'warning' | 'danger';
  size?: number;
}

export function RadarGlyph({ state = 'idle', size = 160 }: RadarGlyphProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';
  const c = size / 2;
  const r1 = size * 0.44;
  const r2 = size * 0.30;
  const r3 = size * 0.17;

  const ringColor =
    state === 'danger' ? t.accentDanger
    : state === 'warning' ? t.accentWarn
    : t.accentScan;

  const sectorD = `M ${c} ${c} L ${c} ${c - r1} A ${r1} ${r1} 0 0 1 ${c + r1 * Math.sin(Math.PI / 3)} ${c - r1 * Math.cos(Math.PI / 3)} Z`;

  return (
    <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`} style={{ overflow: 'visible' }}>
      <defs>
        {!isLight && (
          <radialGradient id="sweep-grad" cx="50%" cy="100%" r="100%">
            <stop offset="0%" stopColor={t.accentScan} stopOpacity="0.35" />
            <stop offset="100%" stopColor={t.accentScan} stopOpacity="0" />
          </radialGradient>
        )}
      </defs>

      {/* Cross-hair grid */}
      <line x1={c} y1={c - r1 - 6} x2={c} y2={c + r1 + 6} stroke={t.lineSubtle} strokeWidth="0.5" />
      <line x1={c - r1 - 6} y1={c} x2={c + r1 + 6} y2={c} stroke={t.lineSubtle} strokeWidth="0.5" />
      <line
        x1={c - r1 * 0.72} y1={c - r1 * 0.72}
        x2={c + r1 * 0.72} y2={c + r1 * 0.72}
        stroke={t.lineSubtle} strokeWidth="0.5" strokeOpacity="0.5"
      />
      <line
        x1={c + r1 * 0.72} y1={c - r1 * 0.72}
        x2={c - r1 * 0.72} y2={c + r1 * 0.72}
        stroke={t.lineSubtle} strokeWidth="0.5" strokeOpacity="0.5"
      />

      {/* Rings — light mode: outer=15%, mid=40%, inner=100% of ringColor */}
      <circle cx={c} cy={c} r={r1} fill="none" stroke={ringColor} strokeWidth="0.8"
        strokeOpacity={isLight ? 0.15 : (state === 'idle' ? 0.18 : 0.38)}
        strokeDasharray={state === 'warning' ? '5 9' : undefined}
      />
      <circle cx={c} cy={c} r={r2} fill="none" stroke={ringColor} strokeWidth="0.8"
        strokeOpacity={isLight ? 0.40 : (state === 'idle' ? 0.26 : 0.5)}
      />
      <circle cx={c} cy={c} r={r3} fill="none" stroke={ringColor} strokeWidth="1"
        strokeOpacity={isLight ? 1.0 : (state === 'idle' ? 0.35 : 0.65)}
      />

      {/* Active sweep */}
      {state === 'active' && (
        <motion.g
          animate={{ rotate: [0, 360] }}
          transition={{ duration: 1.8, repeat: Infinity, ease: 'linear' }}
          style={{ transformOrigin: `${c}px ${c}px` }}
        >
          {!isLight && <path d={sectorD} fill="url(#sweep-grad)" />}
          <line
            x1={c} y1={c}
            x2={c} y2={c - r1}
            stroke={t.accentScan} strokeWidth="1.5" strokeOpacity={isLight ? 0.7 : 0.9}
          />
        </motion.g>
      )}

      {/* Danger ring pulse — dark mode only */}
      {state === 'danger' && !isLight && (
        <motion.circle
          cx={c} cy={c} r={r3}
          fill="none"
          stroke={t.accentDanger}
          strokeWidth="2"
          animate={{ opacity: [0.3, 0.7, 0.3], r: [r3, r3 + 4, r3] }}
          transition={{ duration: 2.2, repeat: Infinity, ease: 'easeInOut' }}
        />
      )}

      {/* Center dot — pulse only in dark + active */}
      {state === 'active' && !isLight ? (
        <motion.circle
          cx={c} cy={c} r={3}
          fill={t.accentScan}
          animate={{ opacity: [0.5, 1, 0.5], r: [2.5, 4.5, 2.5] }}
          transition={{ duration: 1.1, repeat: Infinity, ease: 'easeInOut' }}
        />
      ) : (
        <circle
          cx={c} cy={c} r={3}
          fill={state === 'danger' ? t.accentDanger : state === 'warning' ? t.accentWarn : t.accentScan}
          opacity={0.75}
        />
      )}
    </svg>
  );
}
