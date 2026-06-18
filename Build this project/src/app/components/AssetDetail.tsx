import { X, FileText, Image, Mic, File, FolderOpen, CheckCircle, Trash2 } from 'lucide-react';
import { motion, AnimatePresence } from 'motion/react';
import { useState } from 'react';
import type { ReactNode } from 'react';
import type { Asset } from './mockData';
import { PrivacyBadge } from './PrivacyBadge';
import { useTheme } from './ThemeContext';

interface AssetDetailProps {
  asset: Asset | null;
  onClose: () => void;
}

function getTypeIcon(type: string, accentInfo: string, textSecondary: string, accentWarn: string): ReactNode {
  if (type === 'pdf')   return <FileText size={28} color={accentInfo} />;
  if (type === 'image') return <Image   size={28} color={textSecondary} />;
  if (type === 'audio') return <Mic     size={28} color={accentWarn} />;
  return <File size={28} color={textSecondary} />;
}

const WAVEFORM_BARS = [18, 32, 24, 44, 28, 38, 20, 48, 36, 22, 40, 30, 46, 26, 34, 16, 42, 28, 36, 22, 44, 18, 38, 30];

function AssetPreview({ asset }: { asset: Asset }) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';

  if (asset.type === 'image') {
    return (
      <div style={{
        height: 110,
        background: isLight
          ? t.bgPanelElevated
          : 'linear-gradient(135deg, #0F2419 0%, #1A3828 50%, #0D2018 100%)',
        borderRadius: 12,
        display: 'flex', flexDirection: 'column',
        alignItems: 'center', justifyContent: 'center',
        gap: 8, position: 'relative', overflow: 'hidden',
        border: `1px solid ${t.lineSubtle}`,
      }}>
        {!isLight && (
          <div style={{
            position: 'absolute', inset: 0,
            backgroundImage: `repeating-linear-gradient(0deg, transparent, transparent 19px, ${t.lineSubtle}30 19px, ${t.lineSubtle}30 20px), repeating-linear-gradient(90deg, transparent, transparent 19px, ${t.lineSubtle}30 19px, ${t.lineSubtle}30 20px)`,
            opacity: 0.6,
          }} />
        )}
        <Image size={32} color={t.textSecondary} opacity={0.5} />
        <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', opacity: 0.6, letterSpacing: '0.08em' }}>
          IMAGE · {asset.size}
        </span>
      </div>
    );
  }

  if (asset.type === 'audio') {
    return (
      <div style={{
        height: 110,
        background: t.bgTerminal,
        border: `1px solid ${t.lineSubtle}`,
        borderRadius: 12,
        display: 'flex', flexDirection: 'column',
        alignItems: 'center', justifyContent: 'center',
        gap: 10, padding: '0 20px',
        position: 'relative', overflow: 'hidden',
      }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 2.5, height: 50 }}>
          {WAVEFORM_BARS.map((h, i) => (
            <div key={i} style={{
              width: 3, height: h,
              background: t.accentWarn,
              borderRadius: 2,
              opacity: 0.55,
            }} />
          ))}
        </div>
        <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', opacity: 0.6, letterSpacing: '0.08em' }}>
          AUDIO · {asset.size}
        </span>
      </div>
    );
  }

  if (asset.type === 'pdf') {
    return (
      <div style={{
        height: 110,
        background: t.bgTerminal,
        border: `1px solid ${t.lineSubtle}`,
        borderRadius: 12,
        display: 'flex', alignItems: 'center', justifyContent: 'center',
        gap: 18, padding: '0 20px',
      }}>
        <div style={{ position: 'relative' }}>
          <div style={{
            width: 52, height: 68,
            background: t.bgPanelElevated,
            border: `1px solid ${t.lineSubtle}`,
            borderRadius: '4px 12px 4px 4px',
            display: 'flex', flexDirection: 'column',
            alignItems: 'flex-start',
            padding: '8px 7px',
            gap: 4,
          }}>
            {[100, 85, 100, 70, 90].map((w, i) => (
              <div key={i} style={{
                height: 3, width: `${w}%`,
                background: t.accentInfo, borderRadius: 2, opacity: 0.25,
              }} />
            ))}
          </div>
          <div style={{
            position: 'absolute', top: 0, right: 0,
            width: 12, height: 12,
            background: t.bgKernel,
            borderBottomLeftRadius: 4,
            borderLeft: `1px solid ${t.lineSubtle}`,
            borderBottom: `1px solid ${t.lineSubtle}`,
          }} />
          <div style={{ position: 'absolute', bottom: 4, left: '50%', transform: 'translateX(-50%)' }}>
            <span style={{ color: t.accentInfo, fontSize: 8, fontFamily: 'JetBrains Mono, monospace', fontWeight: 700 }}>
              PDF
            </span>
          </div>
        </div>
        <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', opacity: 0.6, letterSpacing: '0.08em' }}>
          PDF · {asset.size}
        </span>
      </div>
    );
  }

  // Text / default
  return (
    <div style={{
      height: 110,
      background: t.bgTerminal,
      border: `1px solid ${t.lineSubtle}`,
      borderRadius: 12,
      display: 'flex', flexDirection: 'column',
      justifyContent: 'center', padding: '0 20px',
      gap: 5,
    }}>
      {[100, 82, 95, 68, 88, 40].map((w, i) => (
        <div key={i} style={{
          height: 3, width: `${w}%`,
          background: t.textSecondary, borderRadius: 2, opacity: 0.15,
        }} />
      ))}
      <div style={{ marginTop: 4 }}>
        <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', opacity: 0.5, letterSpacing: '0.08em' }}>
          TEXT · {asset.size}
        </span>
      </div>
    </div>
  );
}

const FIELD_LABELS: Record<string, string> = {
  'id-card':    '身份证字段',
  'personal':   '个人信息',
  'sensitive':  '敏感数据',
  'identity':   '身份标识',
  'finance':    '金融信息',
  'credentials': '凭据信息',
  'contract':   '合同内容',
  'passport':   '护照字段',
  'bank-card':  '银行卡号',
  'medical':    '医疗数据',
  'salary':     '薪资信息',
  'property':   '不动产信息',
  'legal':      '法律文件',
};

const SENSITIVE_TAGS = new Set(Object.keys(FIELD_LABELS));

export function AssetDetail({ asset, onClose }: AssetDetailProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';
  const [reviewed, setReviewed] = useState(false);
  const [removed, setRemoved] = useState(false);

  if (!asset) return null;

  const RISK_COLOR: Record<string, string> = {
    HIGH:   t.accentDanger,
    MEDIUM: t.accentWarn,
    LOW:    t.accentSafe,
  };
  const riskColor = RISK_COLOR[asset.risk];

  return (
    <AnimatePresence>
      <motion.div
        key="overlay"
        initial={{ opacity: 0 }}
        animate={{ opacity: 1 }}
        exit={{ opacity: 0 }}
        onClick={onClose}
        style={{
          position: 'absolute', inset: 0,
          background: isLight ? 'rgba(22,36,31,0.35)' : 'rgba(7,19,15,0.75)',
          backdropFilter: 'blur(2px)',
          zIndex: 50,
        }}
      />
      <motion.div
        key="sheet"
        initial={{ y: '100%' }}
        animate={{ y: 0 }}
        exit={{ y: '100%' }}
        transition={{ type: 'spring', damping: 30, stiffness: 300 }}
        style={{
          position: 'absolute',
          bottom: 0, left: 0, right: 0,
          background: t.bgPanel,
          borderTop: `2px solid ${riskColor}`,
          borderRadius: '20px 20px 0 0',
          zIndex: 51,
          maxHeight: '90%',
          overflowY: 'auto',
          paddingBottom: 32,
        }}
        onClick={e => e.stopPropagation()}
      >
        {/* Handle */}
        <div style={{ display: 'flex', justifyContent: 'center', paddingTop: 12, paddingBottom: 4 }}>
          <div style={{ width: 36, height: 4, background: t.lineSubtle, borderRadius: 2 }} />
        </div>

        {/* Header row */}
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '6px 18px 12px' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <div style={{
              width: 40, height: 40, background: t.bgPanelElevated,
              borderRadius: 10, display: 'flex', alignItems: 'center', justifyContent: 'center',
            }}>
              {getTypeIcon(asset.type, t.accentInfo, t.textSecondary, t.accentWarn)}
            </div>
            <div>
              <div style={{
                color: t.textPrimary, fontSize: 13, fontWeight: 600,
                maxWidth: 205, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
              }}>
                {asset.filename}
              </div>
              <div style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', marginTop: 2 }}>
                {asset.mime}
              </div>
            </div>
          </div>
          <button onClick={onClose} style={{ background: 'none', border: 'none', cursor: 'pointer', padding: 6 }}>
            <X size={18} color={t.textSecondary} />
          </button>
        </div>

        <div style={{ padding: '0 18px', display: 'flex', flexDirection: 'column', gap: 12 }}>
          {/* Preview */}
          <AssetPreview asset={asset} />

          {/* Risk section */}
          <div style={{
            background: t.bgPanelElevated,
            border: `1px solid ${riskColor}35`,
            borderLeft: `3px solid ${riskColor}`,
            borderRadius: 10,
            padding: '11px 13px',
          }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 7 }}>
              <PrivacyBadge level={asset.risk} />
              <span style={{ color: t.textPrimary, fontSize: 12, fontWeight: 600 }}>风险原因</span>
            </div>
            <p style={{ color: t.textSecondary, fontSize: 12, lineHeight: 1.55, margin: 0 }}>
              {asset.riskReason}
            </p>

            {/* Matched fields */}
            {asset.risk !== 'LOW' && (
              <div style={{ marginTop: 10, paddingTop: 10, borderTop: `1px solid ${riskColor}18` }}>
                <div style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase', marginBottom: 7 }}>
                  命中字段
                </div>
                <div style={{ display: 'flex', flexWrap: 'wrap', gap: 5 }}>
                  {asset.tags.filter(tag => SENSITIVE_TAGS.has(tag)).map(tag => (
                    <span key={tag} style={{
                      background: `${riskColor}10`,
                      border: `1px solid ${riskColor}28`,
                      color: riskColor,
                      fontSize: 10, padding: '3px 8px',
                      borderRadius: 5, fontFamily: 'JetBrains Mono, monospace',
                    }}>
                      {FIELD_LABELS[tag] || tag}
                    </span>
                  ))}
                </div>
              </div>
            )}
          </div>

          {/* AI Tags */}
          <div>
            <div style={{ color: t.textSecondary, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', marginBottom: 7, letterSpacing: '0.05em' }}>
              AI 标签
            </div>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 5 }}>
              {asset.tags.map(tag => (
                <span key={tag} style={{
                  background: t.bgPanelElevated, border: `1px solid ${t.lineSubtle}`,
                  color: t.accentScan, fontSize: 11, padding: '3px 9px',
                  borderRadius: 5, fontFamily: 'JetBrains Mono, monospace',
                }}>
                  {tag}
                </span>
              ))}
            </div>
          </div>

          {/* Summary */}
          <div>
            <div style={{ color: t.textSecondary, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', marginBottom: 5, letterSpacing: '0.05em' }}>
              本地摘要
            </div>
            <p style={{
              color: t.textPrimary, fontSize: 12, lineHeight: 1.6,
              background: t.bgPanelElevated, borderRadius: 8, padding: '10px 12px', margin: 0,
            }}>
              {asset.summary}
            </p>
          </div>

          {/* Metadata */}
          <div>
            <div style={{ color: t.textSecondary, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', marginBottom: 7, letterSpacing: '0.05em' }}>
              文件元数据
            </div>
            <div style={{ background: t.bgPanelElevated, border: `1px solid ${t.lineSubtle}`, borderRadius: 8, overflow: 'hidden' }}>
              {[
                { k: 'URI',        v: asset.path },
                { k: 'MIME',       v: asset.mime },
                { k: 'Size',       v: asset.size },
                { k: 'Indexed At', v: asset.indexedAt },
              ].map((row, i) => (
                <div key={row.k} style={{
                  display: 'flex', gap: 10, padding: '8px 12px',
                  borderTop: i > 0 ? `1px solid ${t.lineDivider}` : undefined,
                }}>
                  <span style={{ color: t.textSecondary, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', minWidth: 76, flexShrink: 0 }}>
                    {row.k}
                  </span>
                  <span style={{
                    color: t.textPrimary, fontSize: 10, fontFamily: 'JetBrains Mono, monospace',
                    overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', flex: 1,
                  }}>
                    {row.v}
                  </span>
                </div>
              ))}
            </div>
          </div>

          {/* Actions */}
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <button style={{
              width: '100%', height: 44,
              display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 8,
              background: t.bgPanelElevated, border: `1px solid ${t.lineSubtle}`, borderRadius: 12,
              color: t.textPrimary, fontSize: 13, fontWeight: 500, cursor: 'pointer',
            }}>
              <FolderOpen size={15} color={t.textSecondary} />
              Open locally
            </button>
            <button
              onClick={() => setReviewed(true)}
              style={{
                width: '100%', height: 44,
                display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 8,
                background: reviewed ? `${t.accentSafe}10` : t.bgPanelElevated,
                border: `1px solid ${reviewed ? t.accentSafe : t.lineSubtle}`,
                borderRadius: 12,
                color: reviewed ? t.accentSafe : t.textPrimary,
                fontSize: 13, fontWeight: 500, cursor: 'pointer',
              }}
            >
              <CheckCircle size={15} color={reviewed ? t.accentSafe : t.textSecondary} />
              {reviewed ? '已标记为已审计' : 'Mark reviewed'}
            </button>
            <button
              onClick={() => setRemoved(true)}
              style={{
                width: '100%', height: 44,
                display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 8,
                background: removed ? `${t.accentDanger}08` : t.bgPanelElevated,
                border: `1px solid ${removed ? `${t.accentDanger}40` : t.lineSubtle}`,
                borderRadius: 12,
                color: removed ? t.accentDanger : t.textSecondary,
                fontSize: 13, fontWeight: 500, cursor: 'pointer',
              }}
            >
              <Trash2 size={13} />
              {removed ? '已从索引移除（原始文件未受影响）' : 'Remove from index'}
            </button>
          </div>

          {removed && (
            <div style={{
              background: `${t.accentDanger}06`,
              border: `1px solid ${t.accentDanger}18`,
              borderRadius: 8, padding: '9px 12px',
              color: t.textSecondary, fontSize: 11, lineHeight: 1.5,
            }}>
              注意：此操作仅删除 KernelVault 数据库中的记录。原始文件不会被删除或移动。
            </div>
          )}
        </div>
      </motion.div>
    </AnimatePresence>
  );
}
