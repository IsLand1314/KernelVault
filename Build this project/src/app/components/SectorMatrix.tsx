import { useState, useEffect } from 'react';

export type MatrixState = 'idle' | 'active' | 'warning' | 'danger';

interface SectorMatrixProps {
  state?: MatrixState;
  progress?: number; // 0-1
  cols?: number;
  rows?: number;
}

// 40 pre-seeded sector addresses (deterministic, no flicker on mount)
const SEED: string[] = [
  'A7','3F','C2','88','01','FF','2B','D4',
  '6E','09','B1','47','F3','1C','8A','55',
  '2D','90','E4','7B','33','AC','58','1F',
  '6A','C3','0E','79','F1','4D','B8','22',
  '91','5C','D7','38','A4','1B','E6','2F',
];

function makeSeed(count: number): string[] {
  return Array.from({ length: count }, (_, i) => SEED[i % SEED.length]);
}

export function SectorMatrix({
  state = 'idle',
  progress = 0,
  cols = 8,
  rows = 5,
}: SectorMatrixProps) {
  const total = cols * rows;
  const litCount = Math.min(total, Math.floor(progress * total));

  const [hex, setHex] = useState<string[]>(() => makeSeed(total));
  const [flicker, setFlicker] = useState<Set<number>>(new Set());

  // Idle: slow random flicker on 1-2 cells
  useEffect(() => {
    if (state !== 'idle') { setFlicker(new Set()); return; }
    const t = setInterval(() => {
      const next = new Set<number>();
      next.add(Math.floor(Math.random() * total));
      if (Math.random() > 0.5) next.add(Math.floor(Math.random() * total));
      setFlicker(next);
      setHex(prev => {
        const arr = [...prev];
        next.forEach(i => { arr[i] = Math.floor(Math.random() * 256).toString(16).padStart(2, '0').toUpperCase(); });
        return arr;
      });
    }, 950);
    return () => clearInterval(t);
  }, [state, total]);

  // Active: refresh the leading edge cell each tick
  useEffect(() => {
    if (state === 'idle') return;
    setHex(prev => {
      const arr = [...prev];
      if (litCount < total) {
        arr[litCount] = Math.floor(Math.random() * 256).toString(16).padStart(2, '0').toUpperCase();
      }
      return arr;
    });
  }, [litCount, state, total]);

  const CELL_W = 14;
  const CELL_H = 16;

  const accent = state === 'warning' ? '#FFB800' : state === 'danger' ? '#FF4444' : '#00FF66';
  const totalW = cols * CELL_W + (cols - 1); // cells + 1px borders

  return (
    <div style={{ fontFamily: 'JetBrains Mono, monospace', display: 'inline-block', border: '1px solid #0F2015', borderRadius: 2 }}>
      {/* Header bar */}
      <div style={{
        width: totalW,
        padding: '3px 5px',
        background: '#010402',
        borderBottom: '1px solid #0F2015',
        display: 'flex',
        justifyContent: 'space-between',
        alignItems: 'center',
      }}>
        <span style={{ color: '#183020', fontSize: 7, letterSpacing: '0.10em', textTransform: 'uppercase' }}>
          SECTOR·MAP
        </span>
        <span style={{
          color: state === 'idle' ? '#0F2015' : accent,
          fontSize: 7,
          letterSpacing: '0.06em',
          transition: 'color 0.3s',
        }}>
          {litCount.toString().padStart(2, '0')}/{total}
        </span>
      </div>

      {/* Grid */}
      <div style={{ background: '#010402' }}>
        {Array.from({ length: rows }, (_, row) => (
          <div key={row} style={{ display: 'flex' }}>
            {Array.from({ length: cols }, (_, col) => {
              const idx = row * cols + col;
              const isLit = idx < litCount;
              const isEdge = idx === litCount && (state === 'active' || state === 'warning');
              const isDim = flicker.has(idx) && state === 'idle';

              let bg = '#010402';
              let color = '#0D1E12';
              let shadow = 'none';

              if (isLit) {
                bg = '#001608';
                color = accent;
                shadow = `inset 0 0 3px ${accent}20`;
              } else if (isEdge) {
                bg = '#002510';
                color = accent;
                shadow = `inset 0 0 6px ${accent}50`;
              } else if (isDim) {
                color = '#1A3520';
              }

              return (
                <div
                  key={col}
                  style={{
                    width: CELL_W,
                    height: CELL_H,
                    background: bg,
                    borderRight: col < cols - 1 ? '1px solid #050F08' : 'none',
                    borderBottom: row < rows - 1 ? '1px solid #050F08' : 'none',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    fontSize: 7,
                    color,
                    letterSpacing: '-0.01em',
                    boxShadow: shadow,
                    transition: 'background 0.2s, color 0.2s',
                  }}
                >
                  {hex[idx] || '00'}
                </div>
              );
            })}
          </div>
        ))}
      </div>
    </div>
  );
}
