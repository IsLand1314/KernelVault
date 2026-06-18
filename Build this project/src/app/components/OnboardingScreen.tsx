import { Shield, Database, Eye, X } from 'lucide-react';
import type { ReactNode } from 'react';
import { motion } from 'motion/react';
import { RadarGlyph } from './RadarGlyph';
import { useTheme } from './ThemeContext';

interface OnboardingScreenProps {
  onGrant: () => void;
}

const CARD_DATA = [
  {
    key: 'scan',
    title: '只读扫描',
    desc: 'KernelVault 读取相册、音频、PDF、文本的元信息与内容特征，不修改原始文件。',
  },
  {
    key: 'local',
    title: '本地索引',
    desc: '标签、摘要和风险等级只写入本机 SQLite，从不离开你的设备。',
  },
  {
    key: 'safe',
    title: '默认不处置',
    desc: '高风险文件只标记，不自动删除或移动。一切处置动作必须由你确认。',
  },
];

function getCardIcon(key: string, t: { accentInfo: string; accentSafe: string; accentScan: string }): ReactNode {
  if (key === 'scan')  return <Eye      size={18} color={t.accentInfo} />;
  if (key === 'local') return <Database size={18} color={t.accentSafe} />;
  return <Shield size={18} color={t.accentScan} />;
}

const WON_T_DO_LIST = [
  '上传你的文件到云端',
  '自动删除或移动任何原始文件',
  '在你不知情的情况下分享数据',
  '需要注册账户或联网',
  '在后台静默修改你的设备',
];

export function OnboardingScreen({ onGrant }: OnboardingScreenProps) {
  const { t } = useTheme();

  return (
    <motion.div
      initial={{ opacity: 0 }}
      animate={{ opacity: 1 }}
      transition={{ duration: 0.28 }}
      style={{
        width: '100%',
        height: '100%',
        background: t.bgKernel,
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        padding: '40px 24px 32px',
        overflowY: 'auto',
      }}
    >
      {/* Logo + tagline */}
      <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 14, marginBottom: 28 }}>
        <RadarGlyph state="idle" size={130} />
        <div style={{ textAlign: 'center' }}>
          <div style={{
            color: t.textPrimary,
            fontSize: 20,
            fontWeight: 700,
            letterSpacing: '0.02em',
            lineHeight: 1.2,
          }}>
            KernelVault
          </div>
          <div style={{
            color: t.textMuted,
            fontSize: 9,
            fontFamily: 'JetBrains Mono, monospace',
            letterSpacing: '0.12em',
            marginTop: 5,
          }}>
            OFFLINE · SEMANTIC · VAULT · LOCAL ONLY
          </div>
        </div>
      </div>

      {/* Info cards */}
      <div style={{ display: 'flex', flexDirection: 'column', gap: 12, width: '100%', marginBottom: 28 }}>
        {CARD_DATA.map((card, i) => (
          <motion.div
            key={card.key}
            initial={{ opacity: 0, x: -16 }}
            animate={{ opacity: 1, x: 0 }}
            transition={{ delay: 0.1 + i * 0.08, duration: 0.24 }}
            style={{
              background: t.bgPanel,
              border: `1px solid ${t.lineSubtle}`,
              borderRadius: 14,
              padding: '14px 16px',
              display: 'flex',
              gap: 12,
              alignItems: 'flex-start',
            }}
          >
            <div style={{
              width: 36, height: 36,
              background: t.bgPanelElevated,
              borderRadius: 10,
              display: 'flex', alignItems: 'center', justifyContent: 'center',
              flexShrink: 0,
            }}>
              {getCardIcon(card.key, t)}
            </div>
            <div>
              <div style={{ color: t.textPrimary, fontSize: 13, fontWeight: 600, marginBottom: 4, lineHeight: 1.3 }}>
                {card.title}
              </div>
              <div style={{ color: t.textSecondary, fontSize: 12, lineHeight: 1.55 }}>
                {card.desc}
              </div>
            </div>
          </motion.div>
        ))}
      </div>

      {/* "What we won't do" section */}
      <motion.div
        initial={{ opacity: 0, y: 8 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ delay: 0.38, duration: 0.24 }}
        style={{
          width: '100%',
          background: t.bgPanel,
          border: `1px solid ${t.lineSubtle}`,
          borderRadius: 14,
          padding: '14px 16px',
          marginBottom: 20,
        }}
      >
        <div style={{
          color: t.textMuted,
          fontSize: 9,
          fontFamily: 'JetBrains Mono, monospace',
          letterSpacing: '0.10em',
          textTransform: 'uppercase',
          marginBottom: 10,
        }}>
          我们不会做的事
        </div>
        {WON_T_DO_LIST.map((item, i) => (
          <div
            key={i}
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 9,
              paddingTop: i > 0 ? 8 : 0,
              paddingBottom: 8,
              borderBottom: i < WON_T_DO_LIST.length - 1 ? `1px solid ${t.lineDivider}` : 'none',
            }}
          >
            <div style={{
              width: 16, height: 16,
              background: `${t.accentDanger}10`,
              border: `1px solid ${t.accentDanger}20`,
              borderRadius: 4,
              display: 'flex', alignItems: 'center', justifyContent: 'center',
              flexShrink: 0,
            }}>
              <X size={9} color={t.accentDanger} />
            </div>
            <span style={{ color: t.textSecondary, fontSize: 12, lineHeight: 1.3 }}>
              {item}
            </span>
          </div>
        ))}
      </motion.div>

      {/* CTA */}
      <button
        onClick={onGrant}
        style={{
          width: '100%',
          height: 50,
          background: t.accentScan,
          color: t.bgKernel,
          border: 'none',
          borderRadius: 14,
          fontSize: 15,
          fontWeight: 700,
          cursor: 'pointer',
          letterSpacing: '0.01em',
        }}
      >
        开启本地扫描权限
      </button>

      {/* No network badge */}
      <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginTop: 16 }}>
        <div style={{ width: 6, height: 6, borderRadius: '50%', background: t.accentSafe }} />
        <span style={{
          color: t.textSecondary, fontSize: 11,
          fontFamily: 'JetBrains Mono, monospace',
          letterSpacing: '0.06em',
        }}>
          NO NETWORK · NO UPLOAD · LOCAL ONLY
        </span>
      </div>
    </motion.div>
  );
}
