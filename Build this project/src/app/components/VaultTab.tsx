import { useState } from 'react';
import { CheckSquare, CheckCircle, Trash2, X } from 'lucide-react';
import { motion, AnimatePresence } from 'motion/react';
import { assets } from './mockData';
import { AssetCard } from './AssetCard';
import { useTheme } from './ThemeContext';
import type { Asset, RiskLevel, AssetType } from './mockData';

interface VaultTabProps {
  onSelectAsset: (asset: Asset) => void;
}

type RiskFilter = 'All' | RiskLevel;
type TypeFilter = 'All' | AssetType;

const RISK_FILTER_KEYS: { key: RiskFilter; label: string }[] = [
  { key: 'All',    label: '全部风险' },
  { key: 'HIGH',   label: '高风险' },
  { key: 'MEDIUM', label: '中风险' },
  { key: 'LOW',    label: '低风险' },
];

const TYPE_FILTERS: { key: TypeFilter; label: string }[] = [
  { key: 'All',   label: '全部类型' },
  { key: 'image', label: '图片' },
  { key: 'pdf',   label: 'PDF' },
  { key: 'audio', label: '音频' },
  { key: 'text',  label: '文本' },
];

function FilterGroup<T extends string>({
  label, options, active, onSelect,
}: {
  label: string;
  options: { key: T; label: string; color?: string }[];
  active: T;
  onSelect: (k: T) => void;
}) {
  const { t } = useTheme();
  return (
    <div style={{ marginBottom: 8 }}>
      <div style={{
        color: t.textMuted, fontSize: 8,
        fontFamily: 'JetBrains Mono, monospace',
        letterSpacing: '0.08em', textTransform: 'uppercase',
        marginBottom: 6,
      }}>
        {label}
      </div>
      <div style={{ display: 'flex', gap: 5, flexWrap: 'wrap' }}>
        {options.map(opt => {
          const isActive = opt.key === active;
          const accent = opt.color || t.accentScan;
          return (
            <button
              key={String(opt.key)}
              onClick={() => onSelect(opt.key)}
              style={{
                height: 26, padding: '0 10px',
                borderRadius: 6,
                background: isActive ? `${accent}14` : t.bgTerminal,
                border: `1px solid ${isActive ? `${accent}45` : t.lineSubtle}`,
                color: isActive ? accent : t.textSecondary,
                fontSize: 11, fontWeight: isActive ? 600 : 400,
                cursor: 'pointer', whiteSpace: 'nowrap',
                transition: 'all 0.14s',
              }}
            >
              {opt.label}
            </button>
          );
        })}
      </div>
    </div>
  );
}

export function VaultTab({ onSelectAsset }: VaultTabProps) {
  const { t } = useTheme();
  const [riskFilter, setRiskFilter] = useState<RiskFilter>('All');
  const [typeFilter, setTypeFilter] = useState<TypeFilter>('All');
  const [multiSelect, setMultiSelect] = useState(false);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [batchDone, setBatchDone] = useState(false);

  const filtered = assets.filter(a => {
    const riskOk = riskFilter === 'All' || a.risk === riskFilter;
    const typeOk = typeFilter === 'All' || a.type === typeFilter;
    return riskOk && typeOk;
  }).sort((a, b) => {
    const riskOrder = { HIGH: 0, MEDIUM: 1, LOW: 2 };
    return riskOrder[a.risk] - riskOrder[b.risk];
  });

  const toggleSelect = (id: string) => {
    setSelected(prev => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id); else next.add(id);
      return next;
    });
  };

  const exitMultiSelect = () => {
    setMultiSelect(false);
    setSelected(new Set());
    setBatchDone(false);
  };

  const handleBatchReview = () => {
    setBatchDone(true);
    setTimeout(exitMultiSelect, 1200);
  };

  const hasActiveFilter = riskFilter !== 'All' || typeFilter !== 'All';

  const RISK_FILTERS = RISK_FILTER_KEYS.map(f => ({
    ...f,
    color: f.key === 'HIGH' ? t.accentDanger : f.key === 'MEDIUM' ? t.accentWarn : f.key === 'LOW' ? t.accentSafe : undefined,
  }));

  return (
    <div style={{ height: '100%', display: 'flex', flexDirection: 'column', position: 'relative' }}>
      {/* Header */}
      <div style={{ padding: '20px 16px 0', flexShrink: 0 }}>
        <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', marginBottom: 12 }}>
          <div>
            <span style={{ color: t.textPrimary, fontSize: 16, fontWeight: 700 }}>保险箱</span>
            <div style={{ color: t.textSecondary, fontSize: 11, marginTop: 2, lineHeight: 1.3 }}>
              已索引资产库，仅管理 KernelVault 索引
            </div>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <span style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace' }}>
              {filtered.length}/{assets.length}
            </span>
            <button
              onClick={() => { setMultiSelect(v => !v); setSelected(new Set()); setBatchDone(false); }}
              style={{
                background: multiSelect ? `${t.accentScan}10` : t.bgTerminal,
                border: `1px solid ${multiSelect ? `${t.accentScan}35` : t.lineSubtle}`,
                borderRadius: 7,
                padding: '4px 10px',
                color: multiSelect ? t.accentScan : t.textSecondary,
                fontSize: 11, fontWeight: 600, cursor: 'pointer',
                display: 'flex', alignItems: 'center', gap: 5,
              }}
            >
              {multiSelect ? <X size={11} /> : <CheckSquare size={11} />}
              {multiSelect ? '取消' : '批量'}
            </button>
          </div>
        </div>

        {/* Grouped filters */}
        <div style={{
          background: t.bgPanel,
          border: `1px solid ${t.lineSubtle}`,
          borderRadius: 10,
          padding: '10px 12px',
          marginBottom: 10,
        }}>
          <FilterGroup
            label="风险等级"
            options={RISK_FILTERS}
            active={riskFilter}
            onSelect={setRiskFilter}
          />
          <div style={{ height: 1, background: t.lineDivider, margin: '8px 0' }} />
          <FilterGroup
            label="文件类型"
            options={TYPE_FILTERS}
            active={typeFilter}
            onSelect={setTypeFilter}
          />
          {hasActiveFilter && (
            <button
              onClick={() => { setRiskFilter('All'); setTypeFilter('All'); }}
              style={{
                marginTop: 6,
                background: 'none', border: 'none', padding: 0, cursor: 'pointer',
                color: t.textMuted, fontSize: 10,
                fontFamily: 'JetBrains Mono, monospace',
                letterSpacing: '0.06em',
              }}
            >
              清除筛选 ×
            </button>
          )}
        </div>

        {/* Multi-select info bar */}
        <AnimatePresence>
          {multiSelect && (
            <motion.div
              initial={{ height: 0, opacity: 0 }}
              animate={{ height: 'auto', opacity: 1 }}
              exit={{ height: 0, opacity: 0 }}
              transition={{ duration: 0.16 }}
              style={{ overflow: 'hidden', marginBottom: 8 }}
            >
              <div style={{
                background: `${t.accentScan}06`,
                border: `1px solid ${t.accentScan}18`,
                borderRadius: 8, padding: '7px 12px',
                display: 'flex', alignItems: 'center', justifyContent: 'space-between',
              }}>
                <span style={{ color: t.accentScan, fontSize: 11, fontFamily: 'JetBrains Mono, monospace' }}>
                  {selected.size > 0 ? `已选 ${selected.size} 项` : '点击卡片以选择'}
                </span>
                {selected.size > 0 && (
                  <span style={{ color: t.textSecondary, fontSize: 10 }}>批量标记或移出索引</span>
                )}
              </div>
            </motion.div>
          )}
        </AnimatePresence>
      </div>

      {/* Asset list */}
      <div style={{ flex: 1, overflowY: 'auto', padding: '0 16px', paddingBottom: multiSelect && selected.size > 0 ? 96 : 24 }}>
        {filtered.length === 0 ? (
          <div style={{ paddingTop: 40, textAlign: 'center' }}>
            <p style={{ color: t.textSecondary, fontSize: 13, lineHeight: 1.6 }}>该筛选条件下暂无资产</p>
          </div>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            {filtered.map((asset, i) => (
              <div
                key={asset.id}
                onClick={() => multiSelect ? toggleSelect(asset.id) : onSelectAsset(asset)}
                style={{ position: 'relative' }}
              >
                {multiSelect && (
                  <div style={{
                    position: 'absolute', top: 12, right: 12, zIndex: 2,
                    width: 18, height: 18, borderRadius: 4,
                    background: selected.has(asset.id) ? t.accentScan : t.bgPanelElevated,
                    border: `1.5px solid ${selected.has(asset.id) ? t.accentScan : t.lineSubtle}`,
                    display: 'flex', alignItems: 'center', justifyContent: 'center',
                  }}>
                    {selected.has(asset.id) && (
                      <svg width="10" height="8" viewBox="0 0 10 8" fill="none">
                        <path d="M1 4L3.5 6.5L9 1" stroke={t.bgKernel} strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
                      </svg>
                    )}
                  </div>
                )}
                <AssetCard asset={asset} onClick={undefined} index={i} />
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Batch action bar */}
      <AnimatePresence>
        {multiSelect && selected.size > 0 && (
          <motion.div
            initial={{ y: 80, opacity: 0 }}
            animate={{ y: 0, opacity: 1 }}
            exit={{ y: 80, opacity: 0 }}
            transition={{ type: 'spring', damping: 28, stiffness: 300 }}
            style={{
              position: 'absolute', bottom: 0, left: 0, right: 0,
              background: t.bgPanel, borderTop: `1px solid ${t.lineSubtle}`,
              padding: '10px 16px 16px',
              display: 'flex', gap: 8,
            }}
          >
            <button
              onClick={handleBatchReview}
              style={{
                flex: 1, height: 44,
                background: batchDone ? `${t.accentSafe}12` : t.accentScan,
                border: batchDone ? `1px solid ${t.accentSafe}35` : 'none',
                borderRadius: 10,
                color: batchDone ? t.accentSafe : t.bgKernel,
                fontSize: 13, fontWeight: 700, cursor: 'pointer',
                display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 6,
              }}
            >
              <CheckCircle size={14} />
              {batchDone ? '已标记审计' : `标记 ${selected.size} 项已审计`}
            </button>
            <button style={{
              flex: 1, height: 44,
              background: t.bgTerminal,
              border: `1px solid ${t.accentDanger}28`,
              borderRadius: 10,
              color: t.accentDanger, fontSize: 13, fontWeight: 500, cursor: 'pointer',
              display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 6,
            }}>
              <Trash2 size={13} />
              从索引移除
            </button>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}
