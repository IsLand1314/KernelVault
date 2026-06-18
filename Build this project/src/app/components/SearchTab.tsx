import { useState, useEffect } from 'react';
import { Search, X, Clock } from 'lucide-react';
import { motion, AnimatePresence } from 'motion/react';
import { AssetCard } from './AssetCard';
import { assets } from './mockData';
import type { Asset } from './mockData';
import { useTheme } from './ThemeContext';

interface SearchTabProps {
  onSelectAsset: (asset: Asset) => void;
}

const PLACEHOLDERS = [
  '去年买显卡的电子发票',
  '带公章的采购协议',
  '和老王的技术会议录音',
  '护照或身份证照片',
  '含密码的笔记文件',
];

const QUICK_SEARCHES = [
  { label: '找发票',   query: '发票',  color: '#FFD166' },
  { label: '找身份证', query: '身份证', color: '#FF6B6B' },
  { label: '找密码截图', query: '密码', color: '#FF6B6B' },
  { label: '找合同',   query: 'contract', color: '#FFD166' },
  { label: '找银行卡', query: '银行卡',  color: '#FF6B6B' },
  { label: '找护照',   query: 'passport', color: '#FF6B6B' },
];

const RECENT_SEARCHES = ['护照照片', '采购合同', '发票'];

function searchAssets(query: string): Asset[] {
  const q = query.toLowerCase();
  return assets.filter(a =>
    a.filename.toLowerCase().includes(q) ||
    a.summary.toLowerCase().includes(q) ||
    a.tags.some(t => t.toLowerCase().includes(q)) ||
    a.riskReason.toLowerCase().includes(q)
  ).sort((a, b) => {
    const riskOrder = { HIGH: 0, MEDIUM: 1, LOW: 2 };
    return riskOrder[a.risk] - riskOrder[b.risk];
  }).map(a => ({
    ...a,
    matchReason: a.tags.some(t => t.toLowerCase().includes(q))
      ? `Matched tags: ${a.tags.filter(t => t.toLowerCase().includes(q)).join(', ')}`
      : `Matched: ${q}`,
  }));
}

function ArrowChevron() {
  const { t } = useTheme();
  return (
    <svg width="10" height="10" viewBox="0 0 10 10" fill="none">
      <path d="M3.5 2L6.5 5L3.5 8" stroke={t.textMuted} strokeWidth="1.2" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

export function SearchTab({ onSelectAsset }: SearchTabProps) {
  const { t } = useTheme();
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<Asset[]>([]);
  const [searching, setSearching] = useState(false);
  const [placeholderIndex, setPlaceholderIndex] = useState(0);

  useEffect(() => {
    const interval = setInterval(() => {
      setPlaceholderIndex(i => (i + 1) % PLACEHOLDERS.length);
    }, 3000);
    return () => clearInterval(interval);
  }, []);

  useEffect(() => {
    if (!query.trim()) {
      setResults([]);
      setSearching(false);
      return;
    }
    setSearching(true);
    const timer = setTimeout(() => {
      setResults(searchAssets(query));
      setSearching(false);
    }, 350);
    return () => clearTimeout(timer);
  }, [query]);

  const hasQuery = query.trim().length > 0;

  return (
    <div style={{ height: '100%', display: 'flex', flexDirection: 'column', padding: '20px 16px 0' }}>
      <style>{`.kv-search-input::placeholder { color: ${t.textMuted}; opacity: 0.7; }`}</style>
      {/* Search bar */}
      <div style={{
        background: t.bgPanel,
        border: `1px solid ${hasQuery ? `${t.accentScan}30` : t.lineSubtle}`,
        borderRadius: 14,
        padding: '10px 14px',
        display: 'flex',
        alignItems: 'center',
        gap: 10,
        marginBottom: 14,
        flexShrink: 0,
        transition: 'border-color 0.2s',
      }}>
        <Search size={16} color={hasQuery ? t.accentScan : t.textMuted} />
        <input
          value={query}
          onChange={e => setQuery(e.target.value)}
          placeholder={PLACEHOLDERS[placeholderIndex]}
          className="kv-search-input"
          style={{
            flex: 1, background: 'none', border: 'none', outline: 'none',
            color: t.textPrimary, fontSize: 14, fontFamily: 'inherit',
          }}
        />
        {hasQuery && (
          <button onClick={() => setQuery('')} style={{ background: 'none', border: 'none', cursor: 'pointer', padding: 2 }}>
            <X size={14} color={t.textMuted} />
          </button>
        )}
        <div style={{
          background: t.bgTerminal, border: `1px solid ${t.lineSubtle}`,
          borderRadius: 5, padding: '2px 7px',
          color: t.textMuted, fontSize: 9,
          fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em',
          flexShrink: 0,
        }}>
          LOCAL
        </div>
      </div>

      {/* Main content */}
      <div style={{ flex: 1, overflowY: 'auto', paddingBottom: 16 }}>
        {!hasQuery && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            {/* Quick search chips */}
            <div>
              <div style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase', marginBottom: 9 }}>
                一键搜索
              </div>
              <div style={{ display: 'flex', flexWrap: 'wrap', gap: 7 }}>
                {QUICK_SEARCHES.map(qs => (
                  <button
                    key={qs.query}
                    onClick={() => setQuery(qs.query)}
                    style={{
                      background: `${qs.color}08`,
                      border: `1px solid ${qs.color}22`,
                      borderRadius: 8,
                      padding: '6px 12px',
                      color: qs.color,
                      fontSize: 12, fontWeight: 500,
                      cursor: 'pointer',
                      transition: 'all 0.15s',
                    }}
                  >
                    {qs.label}
                  </button>
                ))}
              </div>
            </div>

            {/* Recent searches */}
            <div>
              <div style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase', marginBottom: 9 }}>
                最近搜索
              </div>
              <div style={{
                background: t.bgPanel, border: `1px solid ${t.lineSubtle}`,
                borderRadius: 10, overflow: 'hidden',
              }}>
                {RECENT_SEARCHES.map((s, i) => (
                  <div
                    key={s}
                    onClick={() => setQuery(s)}
                    style={{
                      display: 'flex', alignItems: 'center', gap: 10,
                      padding: '11px 14px',
                      borderBottom: i < RECENT_SEARCHES.length - 1 ? `1px solid ${t.lineDivider}` : 'none',
                      cursor: 'pointer',
                    }}
                  >
                    <Clock size={13} color={t.textMuted} style={{ flexShrink: 0 }} />
                    <span style={{ color: t.textSecondary, fontSize: 13, flex: 1 }}>{s}</span>
                    <ArrowChevron />
                  </div>
                ))}
              </div>
            </div>

            {/* Suggestions */}
            <div>
              <div style={{ color: t.textMuted, fontSize: 9, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.08em', textTransform: 'uppercase', marginBottom: 9 }}>
                搜索示例
              </div>
              <div style={{ display: 'flex', flexDirection: 'column', background: t.bgPanel, border: `1px solid ${t.lineSubtle}`, borderRadius: 10, overflow: 'hidden' }}>
                {PLACEHOLDERS.map((p, i) => (
                  <div
                    key={p}
                    onClick={() => setQuery(p)}
                    style={{
                      color: t.textSecondary, fontSize: 12, lineHeight: 1,
                      cursor: 'pointer',
                      borderBottom: i < PLACEHOLDERS.length - 1 ? `1px solid ${t.lineDivider}` : 'none',
                      padding: '10px 14px',
                      display: 'flex', alignItems: 'center',
                    }}
                  >
                    {p}
                  </div>
                ))}
              </div>
            </div>
          </div>
        )}

        {hasQuery && searching && (
          <div style={{ paddingTop: 32, textAlign: 'center' }}>
            <div style={{ color: t.textMuted, fontSize: 11, fontFamily: 'JetBrains Mono, monospace', letterSpacing: '0.06em' }}>
              本地检索中…
            </div>
          </div>
        )}

        {hasQuery && !searching && results.length === 0 && (
          <div style={{ paddingTop: 48, display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 12 }}>
            <div style={{ width: 56, height: 56, background: t.bgPanel, border: `1px solid ${t.lineSubtle}`, borderRadius: '50%', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
              <Search size={22} color={t.lineSubtle} />
            </div>
            <p style={{ color: t.textSecondary, fontSize: 13, textAlign: 'center', lineHeight: 1.6, margin: 0, maxWidth: 240 }}>
              保险箱里很安静。换个说法试试，或者先运行一次本地扫描。
            </p>
          </div>
        )}

        <AnimatePresence>
          {hasQuery && !searching && results.length > 0 && (
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              style={{ display: 'flex', flexDirection: 'column', gap: 8 }}
            >
              <div style={{ color: t.textMuted, fontSize: 10, fontFamily: 'JetBrains Mono, monospace', marginBottom: 4, letterSpacing: '0.06em' }}>
                {results.length} 个结果 · 高风险优先
              </div>
              {results.map((asset, i) => (
                <AssetCard key={asset.id} asset={asset} onClick={() => onSelectAsset(asset)} showMatchReason index={i} />
              ))}
            </motion.div>
          )}
        </AnimatePresence>
      </div>
    </div>
  );
}
