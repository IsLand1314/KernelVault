import { Shield, WifiOff, Lock, Cpu, AlertTriangle, ArrowRight, Activity } from 'lucide-react';
import { PieChart, Pie, Cell, ResponsiveContainer } from 'recharts';
import { motion } from 'motion/react';
import { assets, stats } from './mockData';
import { AssetCard } from './AssetCard';
import { StatusPill } from './StatusPill';
import { useTheme } from './ThemeContext';
import type { Asset } from './mockData';

interface GuardTabProps {
  onSelectAsset: (asset: Asset) => void;
}

const ENV_CHECKS_DATA = [
  { label: 'Root Detection',   status: 'CLEAR', ok: true,  isWarn: false },
  { label: 'Frida / Hook',     status: 'CLEAR', ok: true,  isWarn: false },
  { label: 'Xposed Framework', status: 'CLEAR', ok: true,  isWarn: false },
  { label: 'ADB Enabled',      status: 'WARN',  ok: false, isWarn: true },
  { label: 'USB Debugging',    status: 'WARN',  ok: false, isWarn: true },
];

const PERMISSION_LIST = [
  { label: 'READ_MEDIA_IMAGES',     status: 'GRANTED', ok: true },
  { label: 'READ_MEDIA_AUDIO',      status: 'GRANTED', ok: true },
  { label: 'READ_MEDIA_VIDEO',      status: 'GRANTED', ok: true },
  { label: 'READ_EXTERNAL_STORAGE', status: 'GRANTED', ok: true },
  { label: 'INTERNET',              status: 'DENIED',  ok: false },
];

const unreviewed = 7;

export function GuardTab({ onSelectAsset }: GuardTabProps) {
  const { t } = useTheme();
  const isLight = t.mode === 'light';

  const highRiskAssets = assets.filter(a => a.risk === 'HIGH');

  const riskData = [
    { name: 'HIGH',   value: stats.highRisk,   color: t.accentDanger },
    { name: 'MEDIUM', value: stats.mediumRisk,  color: t.accentWarn },
    { name: 'LOW',    value: stats.lowRisk,     color: t.accentSafe },
  ];

  const envChecks = ENV_CHECKS_DATA.map(c => ({
    ...c,
    color: c.status === 'CLEAR' ? t.accentSafe : t.accentWarn,
  }));

  return (
    <div style={{ height: '100%', overflowY: 'auto', padding: '20px 16px 24px' }}>
      {/* Header */}
      <div style={{ marginBottom: 14 }}>
        <div style={{ color: t.textPrimary, fontSize: 18, fontWeight: 700, marginBottom: 3 }}>隐私防线</div>
        <div style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.06em' }}>
          本地安全 · 审计中心 · 离线运行
        </div>
      </div>

      {/* Action summary card */}
      <motion.div
        initial={{ opacity: 0, y: -6 }}
        animate={{ opacity: 1, y: 0 }}
        transition={{ duration: 0.22 }}
        style={{
          background: `${t.accentDanger}06`,
          border: `1px solid ${t.accentDanger}25`,
          borderRadius: 14,
          padding: '13px 15px',
          marginBottom: 12,
          display: 'flex', alignItems: 'center', justifyContent: 'space-between',
        }}
      >
        <div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 6, marginBottom: 3 }}>
            <AlertTriangle size={13} color={t.accentDanger} />
            <span style={{ color: t.accentDanger, fontSize: 13, fontWeight: 600 }}>
              {stats.highRisk} 个高风险资产
            </span>
          </div>
          <div style={{ color: t.textSecondary, fontSize: 11, lineHeight: 1.4 }}>
            其中 <span style={{ color: t.accentWarn, fontWeight: 600 }}>{unreviewed} 个</span>未审计，需要处理
          </div>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 4, color: t.accentDanger, fontSize: 11 }}>
          立即处理
          <ArrowRight size={12} />
        </div>
      </motion.div>

      {/* Risk donut chart */}
      <motion.div
        initial={{ opacity: 0, scale: 0.96 }}
        animate={{ opacity: 1, scale: 1 }}
        transition={{ duration: 0.28 }}
        style={{
          background: t.bgPanel,
          border: `1px solid ${t.lineSubtle}`,
          borderRadius: 18,
          padding: '16px',
          marginBottom: 12,
        }}
      >
        <div style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', marginBottom: 12, letterSpacing: '0.06em' }}>
          RISK RADAR
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 14 }}>
          <div style={{ width: 120, height: 120, flexShrink: 0, position: 'relative' }}>
            <ResponsiveContainer width="100%" height="100%">
              <PieChart>
                <Pie
                  data={riskData}
                  cx="50%" cy="50%"
                  innerRadius={36}
                  outerRadius={54}
                  paddingAngle={2}
                  dataKey="value"
                  strokeWidth={0}
                >
                  {riskData.map((entry, index) => (
                    <Cell key={index} fill={entry.color} opacity={0.85} />
                  ))}
                </Pie>
              </PieChart>
            </ResponsiveContainer>
            <div style={{
              position: 'absolute', inset: 0,
              display: 'flex', flexDirection: 'column',
              alignItems: 'center', justifyContent: 'center',
              pointerEvents: 'none',
            }}>
              <div style={{ color: t.textPrimary, fontSize: 16, fontWeight: 700, lineHeight: 1 }}>
                {stats.total}
              </div>
              <div style={{ color: t.textMuted, fontSize: 8, fontFamily: 'JetBrains Mono, monospace', marginTop: 2 }}>
                TOTAL
              </div>
            </div>
          </div>
          <div style={{ flex: 1, display: 'flex', flexDirection: 'column', gap: 8 }}>
            {riskData.map(item => (
              <div key={item.name} style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <div style={{ width: 7, height: 7, borderRadius: 2, background: item.color, flexShrink: 0 }} />
                <span style={{ color: t.textSecondary, fontSize: 11, fontFamily: 'JetBrains Mono, monospace', flex: 1 }}>
                  {item.name}
                </span>
                <span style={{ color: item.color, fontSize: 18, fontWeight: 700, lineHeight: 1 }}>
                  {item.value}
                </span>
              </div>
            ))}
          </div>
        </div>
      </motion.div>

      {/* High risk queue */}
      <div style={{ marginBottom: 12 }}>
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 10 }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <AlertTriangle size={11} color={t.accentDanger} />
            <span style={{ color: t.textPrimary, fontSize: 12, fontWeight: 600 }}>待审计</span>
          </div>
          <span style={{
            background: `${t.accentDanger}10`,
            border: `1px solid ${t.accentDanger}28`,
            color: t.accentDanger, fontSize: 9,
            fontFamily: 'JetBrains Mono, monospace',
            padding: '2px 7px', borderRadius: 5,
            letterSpacing: '0.04em',
          }}>
            {unreviewed} 未审计
          </span>
        </div>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
          {highRiskAssets.slice(0, 3).map((asset, i) => (
            <AssetCard key={asset.id} asset={asset} onClick={() => onSelectAsset(asset)} index={i} />
          ))}
        </div>
      </div>

      {/* Status panels */}
      <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
        {/* Environment Audit */}
        <div style={{
          background: t.bgPanel, border: `1px solid ${t.lineSubtle}`,
          borderRadius: 12, padding: '14px 16px',
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 12 }}>
            <Activity size={14} color={t.accentInfo} />
            <span style={{ color: t.textPrimary, fontSize: 13, fontWeight: 600 }}>Environment Audit</span>
            <span style={{
              marginLeft: 'auto',
              background: `${t.accentWarn}12`,
              border: `1px solid ${t.accentWarn}30`,
              color: t.accentWarn, fontSize: 10,
              fontFamily: 'JetBrains Mono, monospace',
              padding: '2px 7px', borderRadius: 4,
            }}>
              2 WARN
            </span>
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 7 }}>
            {envChecks.map(check => (
              <div key={check.label} style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <span style={{ color: t.textSecondary, fontSize: 11, fontFamily: 'JetBrains Mono, monospace' }}>
                  {check.label}
                </span>
                <div style={{ display: 'flex', alignItems: 'center', gap: 5 }}>
                  <div style={{
                    width: 5, height: 5, borderRadius: '50%',
                    background: check.color,
                    boxShadow: isLight ? 'none' : `0 0 4px ${check.color}`,
                  }} />
                  <span style={{ fontSize: 10, fontFamily: 'JetBrains Mono, monospace', fontWeight: 700, color: check.color }}>
                    {check.status}
                  </span>
                </div>
              </div>
            ))}
          </div>
          <div style={{
            marginTop: 10, paddingTop: 10, borderTop: `1px solid ${t.lineDivider}`,
            color: t.textSecondary, fontSize: 10, lineHeight: 1.5,
          }}>
            ADB 和 USB 调试已开启，建议在日常使用时关闭。风险等级：提示，非高危。
          </div>
        </div>

        {/* Permissions */}
        <div style={{
          background: t.bgPanel, border: `1px solid ${t.lineSubtle}`,
          borderRadius: 12, padding: '14px 16px',
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 10 }}>
            <Lock size={14} color={t.accentSafe} />
            <span style={{ color: t.textPrimary, fontSize: 13, fontWeight: 600 }}>Permission Audit</span>
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
            {PERMISSION_LIST.map(p => (
              <div key={p.label} style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                <span style={{ color: t.textSecondary, fontSize: 10, fontFamily: 'JetBrains Mono, monospace' }}>
                  {p.label}
                </span>
                <span style={{
                  fontSize: 10, fontFamily: 'JetBrains Mono, monospace', fontWeight: 700,
                  color: p.ok ? t.accentSafe : t.accentDanger,
                }}>
                  {p.status}
                </span>
              </div>
            ))}
          </div>
        </div>

        {/* Offline proof */}
        <div style={{
          background: t.bgTerminal,
          border: `1px solid ${t.accentSafe}22`,
          borderRadius: 12, padding: '14px 16px',
          display: 'flex', gap: 12, alignItems: 'center',
        }}>
          <div style={{
            width: 40, height: 40, background: `${t.accentSafe}10`,
            borderRadius: 10, display: 'flex', alignItems: 'center', justifyContent: 'center',
            flexShrink: 0,
          }}>
            <WifiOff size={18} color={t.accentSafe} />
          </div>
          <div>
            <div style={{ color: t.accentSafe, fontSize: 13, fontWeight: 600, marginBottom: 3 }}>
              Offline Proof
            </div>
            <div style={{ color: t.textSecondary, fontSize: 11, lineHeight: 1.5 }}>
              App 无 INTERNET 权限。所有扫描、索引和搜索均在本机完成，不产生任何网络请求。
            </div>
          </div>
        </div>

        {/* Model runtime */}
        <div style={{
          background: t.bgPanel, border: `1px solid ${t.lineSubtle}`,
          borderRadius: 12, padding: '14px 16px',
        }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 10 }}>
            <Cpu size={14} color={t.accentInfo} />
            <span style={{ color: t.textPrimary, fontSize: 13, fontWeight: 600 }}>Model Runtime</span>
          </div>
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <StatusPill status="ready" label="MNN Ready" detail={stats.runtime} />
            <StatusPill status="info" label={stats.modelName} detail="quantized int4" />
            <div style={{
              color: t.textMuted, fontSize: 9,
              fontFamily: 'JetBrains Mono, monospace',
              opacity: 0.6, wordBreak: 'break-all', marginTop: 2,
            }}>
              {stats.modelPath}
            </div>
          </div>
        </div>

        {/* Security notice */}
        <div style={{
          background: t.bgTerminal, border: `1px solid ${t.lineSubtle}`,
          borderRadius: 10, padding: '11px 14px',
        }}>
          <div style={{ display: 'flex', gap: 8 }}>
            <Shield size={13} color={t.textSecondary} style={{ flexShrink: 0, marginTop: 2 }} />
            <p style={{ color: t.textSecondary, fontSize: 11, lineHeight: 1.6, margin: 0 }}>
              KernelVault 当前只建立本地索引。任何移动、删除、隔离文件的动作，都必须由你确认。
            </p>
          </div>
        </div>
      </div>
    </div>
  );
}
