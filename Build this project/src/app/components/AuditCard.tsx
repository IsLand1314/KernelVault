import { useState, useEffect } from 'react';
import { motion } from 'motion/react';
import type { Asset } from './mockData';

interface AuditCardProps {
  asset: Asset;
  onClick?: () => void;
  index?: number;
}

// Risk trigger operators derived from tags
const TAG_HIT: Record<string, string> = {
  'id-card': '"身份证"',
  'passport': '"MRZ"',
  'bank-card': '"卡号模式"',
  'credentials': '"token/pw"',
  'contract': '"签章"',
  'salary': '"薪资明细"',
  'medical': '"诊断数据"',
  'property': '"不动产证"',
  'invoice': '"购买人"',
  'confidential': '"api_key"',
  'sensitive': '"PII字段"',
};

// Deterministic entropy values per asset ID
const ENTROPY: Record<string, number> = {
  '1': 5.8, '2': 6.8, '3': 7.1, '4': 7.4,
  '5': 5.4, '6': 6.9, '7': 5.6, '8': 3.2,
  '9': 7.4, '10': 3.1, '11': 5.7, '12': 5.3,
  '13': 3.0, '14': 2.8, '15': 5.9,
};

const RISK_ACCENT: Record<string, string> = {
  HIGH: '#FF4444',
  MEDIUM: '#FFB800',
  LOW: '#00FF66',
};

function BlinkingCursor() {
  const [on, setOn] = useState(true);
  useEffect(() => {
    const t = setInterval(() => setOn(v => !v), 580);
    return () => clearInterval(t);
  }, []);
  return (
    <span style={{ opacity: on ? 1 : 0, transition: 'none' }}>█</span>
  );
}

export function AuditCard({ asset, onClick, index = 0 }: AuditCardProps) {
  const accent = RISK_ACCENT[asset.risk] || '#00FF66';
  const entropy = ENTROPY[asset.id] ?? 5.0;
  const isPending = asset.risk === 'HIGH' && !asset.reviewed;

  const hits = asset.tags
    .filter(t => TAG_HIT[t])
    .map(t => TAG_HIT[t])
    .slice(0, 2);

  // Shorten path for display — keep last 2 segments
  const pathParts = asset.path.split('/');
  const shortPath = pathParts.slice(-3).join('/');

  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ delay: index * 0.04, duration: 0.18 }}
      onClick={onClick}
      style={{
        background: '#050B07',
        border: `1px solid #0F2015`,
        borderLeft: `2px solid ${accent}`,
        borderRadius: 2,
        cursor: onClick ? 'pointer' : 'default',
        fontFamily: 'JetBrains Mono, monospace',
        overflow: 'hidden',
      }}
    >
      {/* Top row: filename + status */}
      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        padding: '8px 10px 4px',
        gap: 8,
      }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flex: 1, minWidth: 0 }}>
          <span style={{ color: accent, fontSize: 9, flexShrink: 0 }}>!</span>
          <span style={{
            color: '#C8E8C0',
            fontSize: 11,
            fontWeight: 700,
            overflow: 'hidden',
            textOverflow: 'ellipsis',
            whiteSpace: 'nowrap',
            letterSpacing: '-0.01em',
          }}>
            {asset.filename}
          </span>
        </div>
        <div style={{ flexShrink: 0, display: 'flex', alignItems: 'center', gap: 3 }}>
          {isPending ? (
            <span style={{ color: '#FFB800', fontSize: 8, letterSpacing: '0.05em' }}>
              [PENDING_AUDIT]<BlinkingCursor />
            </span>
          ) : (
            <span style={{
              color: accent,
              fontSize: 8,
              letterSpacing: '0.08em',
              border: `1px solid ${accent}40`,
              padding: '1px 5px',
              borderRadius: 1,
            }}>
              {asset.risk}
            </span>
          )}
        </div>
      </div>

      {/* Physical path */}
      <div style={{
        padding: '0 10px 4px',
        color: '#1A4025',
        fontSize: 9,
        letterSpacing: '-0.01em',
        overflow: 'hidden',
        textOverflow: 'ellipsis',
        whiteSpace: 'nowrap',
      }}>
        /{shortPath}
      </div>

      {/* MIME + size + date */}
      <div style={{
        padding: '0 10px 6px',
        color: '#183020',
        fontSize: 9,
        letterSpacing: '0.02em',
      }}>
        {asset.mime} · {asset.size} · {asset.indexedAt}
      </div>

      {/* Divider */}
      <div style={{ height: 1, background: '#0A1A0F', marginLeft: 10, marginRight: 10 }} />

      {/* Risk trigger operators row */}
      <div style={{
        padding: '6px 10px 8px',
        display: 'flex',
        alignItems: 'center',
        gap: 6,
        flexWrap: 'wrap',
      }}>
        {hits.map(h => (
          <span
            key={h}
            style={{
              color: accent,
              fontSize: 9,
              border: `1px solid ${accent}30`,
              padding: '1px 6px',
              borderRadius: 1,
              background: `${accent}08`,
              letterSpacing: '0.02em',
            }}
          >
            [Hit: {h}]
          </span>
        ))}
        <span style={{
          color: entropy > 6.5 ? '#FFB800' : '#2A5035',
          fontSize: 9,
          border: `1px solid ${entropy > 6.5 ? '#FFB80030' : '#0F2015'}`,
          padding: '1px 6px',
          borderRadius: 1,
          background: entropy > 6.5 ? 'rgba(255,184,0,0.05)' : 'transparent',
        }}>
          [Entropy: {entropy.toFixed(1)}]
        </span>
        {asset.tags.includes('sensitive') || asset.tags.includes('personal') ? (
          <span style={{
            color: '#2A5035',
            fontSize: 9,
            border: '1px solid #0F2015',
            padding: '1px 6px',
            borderRadius: 1,
          }}>
            [PII: {asset.risk}]
          </span>
        ) : null}
      </div>
    </motion.div>
  );
}
