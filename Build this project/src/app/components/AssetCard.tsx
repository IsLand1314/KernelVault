import { FileText, Image, Mic, File } from 'lucide-react';
import { motion } from 'motion/react';
import type { ReactNode } from 'react';
import type { Asset } from './mockData';
import { PrivacyBadge } from './PrivacyBadge';
import { useTheme } from './ThemeContext';

interface AssetCardProps {
  asset: Asset;
  onClick?: () => void;
  showMatchReason?: boolean;
  index?: number;
}

function getTypeIcon(type: string, accentInfo: string, textSecondary: string, accentWarn: string): ReactNode {
  if (type === 'pdf')   return <FileText size={16} color={accentInfo} />;
  if (type === 'image') return <Image   size={16} color={textSecondary} />;
  if (type === 'audio') return <Mic     size={16} color={accentWarn} />;
  return <File size={16} color={textSecondary} />;
}

export function AssetCard({ asset, onClick, showMatchReason = false, index = 0 }: AssetCardProps) {
  const { t } = useTheme();

  const RISK_BORDER: Record<string, string> = {
    HIGH:   t.accentDanger,
    MEDIUM: t.accentWarn,
    LOW:    t.accentSafe,
  };
  const RISK_BG_TINT: Record<string, string> = {
    HIGH:   `${t.accentDanger}05`,
    MEDIUM: 'transparent',
    LOW:    'transparent',
  };

  return (
    <motion.div
      initial={{ opacity: 0, y: 10 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ delay: index * 0.035, duration: 0.22 }}
      onClick={onClick}
      style={{
        background: RISK_BG_TINT[asset.risk] || t.bgPanel,
        backgroundColor: t.bgPanel,
        border: `1px solid ${t.lineSubtle}`,
        borderLeft: `3px solid ${RISK_BORDER[asset.risk]}`,
        borderRadius: 14,
        padding: '14px 14px 12px',
        cursor: onClick ? 'pointer' : 'default',
        position: 'relative',
        overflow: 'hidden',
      }}
    >
      {/* Header row */}
      <div style={{ display: 'flex', alignItems: 'flex-start', gap: 10, marginBottom: 6 }}>
        <div style={{
          width: 32, height: 32,
          background: t.bgPanelElevated,
          borderRadius: 8,
          display: 'flex', alignItems: 'center', justifyContent: 'center',
          flexShrink: 0,
        }}>
          {getTypeIcon(asset.type, t.accentInfo, t.textSecondary, t.accentWarn)}
        </div>
        <div style={{ flex: 1, minWidth: 0 }}>
          <div style={{
            color: t.textPrimary,
            fontSize: 13,
            fontWeight: 600,
            overflow: 'hidden',
            textOverflow: 'ellipsis',
            whiteSpace: 'nowrap',
            lineHeight: 1.3,
            marginBottom: 2,
          }}>
            {asset.filename}
          </div>
          <div style={{
            color: t.textSecondary,
            fontSize: 10,
            fontFamily: 'JetBrains Mono, monospace',
            opacity: 0.8,
            lineHeight: 1.2,
          }}>
            {asset.mime} · {asset.size}
          </div>
        </div>
        <PrivacyBadge level={asset.risk} small />
      </div>

      {/* Summary */}
      <div style={{
        color: t.textSecondary,
        fontSize: 12,
        lineHeight: 1.5,
        marginBottom: 8,
        overflow: 'hidden',
        display: '-webkit-box',
        WebkitLineClamp: 2,
        WebkitBoxOrient: 'vertical' as const,
      }}>
        {asset.summary}
      </div>

      {/* Tags */}
      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 4, marginBottom: showMatchReason && asset.matchReason ? 8 : 0 }}>
        {asset.tags.slice(0, 4).map(tag => (
          <span key={tag} style={{
            background: t.bgPanelElevated,
            border: `1px solid ${t.lineSubtle}`,
            color: t.textSecondary,
            fontSize: 10,
            padding: '2px 7px',
            borderRadius: 4,
            fontFamily: 'JetBrains Mono, monospace',
          }}>
            {tag}
          </span>
        ))}
      </div>

      {/* Match reason */}
      {showMatchReason && asset.matchReason && (
        <div style={{
          color: t.accentScan,
          fontSize: 11,
          fontFamily: 'JetBrains Mono, monospace',
          opacity: 0.8,
          paddingTop: 4,
          borderTop: `1px solid ${t.lineSubtle}`,
        }}>
          {asset.matchReason}
        </div>
      )}
    </motion.div>
  );
}
