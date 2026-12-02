import React, { useState } from "react";
import { formatMoney } from "../types/ledger";

export interface DailyPoint {
  day: string;
  amt: number;
}

const ARTISTIC_PALETTE = [
  "#6366f1",
  "#ec4899",
  "#f59e0b",
  "#10b981",
  "#06b6d4",
  "#a855f7",
];

export const SpendAreaChart: React.FC<{ data: DailyPoint[]; masked: boolean }> = ({ data, masked }) => {
  const [hoverIdx, setHoverIdx] = useState<number | null>(null);
  if (data.length === 0) {
    return (
      <div style={{ height: 190, display: "grid", placeItems: "center", color: "var(--muted)", fontSize: 13 }}>
        本月暂无每日支出曲线
      </div>
    );
  }

  const w = 520;
  const h = 190;
  const padX = 26;
  const padY = 22;
  const maxVal = Math.max(...data.map((d) => d.amt), 1);
  const avgVal = data.reduce((s, d) => s + d.amt, 0) / data.length;

  const pts = data.map((d, i) => {
    const x = data.length === 1 ? w / 2 : padX + (i / (data.length - 1)) * (w - padX * 2);
    const y = h - padY - (d.amt / maxVal) * (h - padY * 2 - 14);
    return { ...d, x, y };
  });

  const linePath = pts.reduce((acc, p, i) => {
    if (i === 0) return `M ${p.x} ${p.y}`;
    const prev = pts[i - 1];
    const cx = (prev.x + p.x) / 2;
    return `${acc} C ${cx} ${prev.y}, ${cx} ${p.y}, ${p.x} ${p.y}`;
  }, "");

  const areaPath =
    pts.length === 1
      ? `M ${pts[0].x - 32} ${h - padY} L ${pts[0].x} ${pts[0].y} L ${pts[0].x + 32} ${h - padY} Z`
      : `${linePath} L ${pts[pts.length - 1].x} ${h - padY} L ${pts[0].x} ${h - padY} Z`;

  const avgY = h - padY - (avgVal / maxVal) * (h - padY * 2 - 14);
  const active = hoverIdx !== null ? pts[hoverIdx] : pts[pts.length - 1];

  return (
    <div>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "baseline", marginBottom: 8 }}>
        <div className="num" style={{ fontSize: 21, fontWeight: 800 }}>
          {active ? formatMoney(active.amt, "CNY", masked) : "-"}
          <span style={{ fontSize: 12, fontWeight: 600, color: "var(--rose)", marginLeft: 8 }}>
            {active ? `${active.day} 日支出` : ""}
          </span>
        </div>
        <span className="badge badge-primary num">日均 {formatMoney(avgVal, "CNY", masked)}</span>
      </div>

      <svg viewBox={`0 0 ${w} ${h}`} style={{ width: "100%", height: 178, overflow: "visible" }}>
        <defs>
          <linearGradient id="prismAreaGrad" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" stopColor="#6366f1" stopOpacity="0.35" />
            <stop offset="50%" stopColor="#ec4899" stopOpacity="0.22" />
            <stop offset="100%" stopColor="#f59e0b" stopOpacity="0.06" />
          </linearGradient>
          <linearGradient id="prismLineGrad" x1="0" y1="0" x2="1" y2="0">
            <stop offset="0%" stopColor="#6366f1" />
            <stop offset="50%" stopColor="#ec4899" />
            <stop offset="100%" stopColor="#f59e0b" />
          </linearGradient>
          <linearGradient id="prismBarGrad" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="#ec4899" stopOpacity="0.65" />
            <stop offset="100%" stopColor="#6366f1" stopOpacity="0.16" />
          </linearGradient>
        </defs>

        <line
          x1={padX}
          y1={avgY}
          x2={w - padX}
          y2={avgY}
          stroke="var(--border-strong)"
          strokeDasharray="5 5"
          strokeWidth="1.2"
        />

        <path d={areaPath} fill="url(#prismAreaGrad)" />
        {pts.length > 1 && (
          <path
            d={linePath}
            fill="none"
            stroke="url(#prismLineGrad)"
            strokeWidth="3.5"
            strokeLinecap="round"
            strokeDasharray="1400"
            style={{ animation: "svgPathReveal 1.1s cubic-bezier(0.22, 1, 0.36, 1) forwards" }}
          />
        )}

        {pts.map((p, idx) => {
          const isActive = (hoverIdx ?? pts.length - 1) === idx;
          return (
            <g
              key={p.day}
              style={{ cursor: "pointer" }}
              onMouseEnter={() => setHoverIdx(idx)}
              onMouseLeave={() => setHoverIdx(null)}
            >
              <rect x={p.x - 18} y={0} width={36} height={h} fill="transparent" />
              {pts.length <= 4 && (
                <rect
                  x={p.x - 12}
                  y={p.y}
                  width={24}
                  height={Math.max(5, h - padY - p.y)}
                  rx={8}
                  fill="url(#prismBarGrad)"
                  opacity={isActive ? 0.95 : 0.45}
                  style={{ transition: "opacity 0.2s ease" }}
                />
              )}
              {isActive && (
                <circle
                  cx={p.x}
                  cy={p.y}
                  r={11}
                  fill="#ec4899"
                  opacity="0.22"
                  style={{ transformOrigin: `${p.x}px ${p.y}px`, animation: "pulseRing 2s infinite" }}
                />
              )}
              <circle
                cx={p.x}
                cy={p.y}
                r={isActive ? 6 : 4}
                fill="var(--surface-solid)"
                stroke={isActive ? "#ec4899" : "#6366f1"}
                strokeWidth={isActive ? 3 : 2.2}
                style={{ transition: "all 0.2s ease" }}
              />
              <text
                x={p.x}
                y={h - 2}
                textAnchor="middle"
                fontSize="11"
                fill={isActive ? "var(--text)" : "var(--muted)"}
                fontWeight={isActive ? "700" : "500"}
              >
                {p.day}日
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
};

export interface DonutSlice {
  id: string;
  label: string;
  emoji: string;
  color: string;
  value: number;
}

export const CategoryDonut: React.FC<{
  slices: DonutSlice[];
  total: number;
  masked: boolean;
}> = ({ slices, total, masked }) => {
  const [hoverId, setHoverId] = useState<string | null>(null);
  const r = 56;
  const cx = 76;
  const cy = 76;
  const circ = 2 * Math.PI * r;

  let accOffset = 0;
  const coloredSlices = slices.map((s, idx) => ({
    ...s,
    artColor: ARTISTIC_PALETTE[idx % ARTISTIC_PALETTE.length] || s.color,
  }));
  const activeSlice = coloredSlices.find((s) => s.id === hoverId) || coloredSlices[0];

  return (
    <div style={{ display: "grid", gridTemplateColumns: "158px minmax(0, 1fr)", gap: 16, alignItems: "center" }}>
      <svg viewBox="0 0 152 152" style={{ width: 152, height: 152 }}>
        <circle cx={cx} cy={cy} r={r} fill="none" stroke="var(--bg-subtle)" strokeWidth="18" />
        {total > 0 &&
          coloredSlices.slice(0, 6).map((s) => {
            const frac = s.value / total;
            const dash = Math.max(0, frac * circ - 3);
            const dashOffset = -accOffset;
            accOffset += frac * circ;
            const isHover = hoverId === s.id;
            return (
              <circle
                key={s.id}
                cx={cx}
                cy={cy}
                r={r}
                fill="none"
                stroke={s.artColor}
                strokeWidth={isHover ? 22 : 17}
                strokeLinecap="round"
                strokeDasharray={`${dash} ${circ}`}
                strokeDashoffset={dashOffset}
                transform={`rotate(-90 ${cx} ${cy})`}
                style={{ cursor: "pointer", transition: "stroke-width 0.2s cubic-bezier(0.22, 1, 0.36, 1)" }}
                onMouseEnter={() => setHoverId(s.id)}
                onMouseLeave={() => setHoverId(null)}
              />
            );
          })}
        <text x={cx} y={cy - 5} textAnchor="middle" fontSize="11.5" fill="var(--muted)" fontWeight="600">
          {activeSlice ? `${activeSlice.emoji} ${activeSlice.label}` : "本月合计"}
        </text>
        <text x={cx} y={cy + 16} textAnchor="middle" fontSize="15" fill="var(--text)" fontWeight="800" className="num">
          {activeSlice && total > 0
            ? `${Math.round((activeSlice.value / total) * 100)}%`
            : formatMoney(total, "CNY", masked)}
        </text>
      </svg>

      <div style={{ display: "flex", flexDirection: "column", gap: 8, minWidth: 0 }}>
        {coloredSlices.slice(0, 5).map((s) => {
          const pct = total > 0 ? Math.round((s.value / total) * 100) : 0;
          const isHover = hoverId === s.id;
          return (
            <div
              key={s.id}
              onMouseEnter={() => setHoverId(s.id)}
              onMouseLeave={() => setHoverId(null)}
              style={{
                display: "flex",
                alignItems: "center",
                justifyContent: "space-between",
                gap: 8,
                fontSize: 13,
                cursor: "pointer",
                padding: "5px 8px",
                borderRadius: 10,
                background: isHover ? "var(--surface-hover)" : "transparent",
                transform: isHover ? "translateX(3px)" : "none",
                transition: "all 0.18s ease",
              }}
            >
              <span style={{ display: "flex", alignItems: "center", gap: 7, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                <span style={{ width: 10, height: 10, borderRadius: 99, background: s.artColor, boxShadow: `0 0 8px ${s.artColor}66`, flexShrink: 0 }} />
                <span>{s.emoji}</span>
                <span>{s.label}</span>
              </span>
              <span className="num" style={{ fontWeight: 700, whiteSpace: "nowrap" }}>
                {formatMoney(s.value, "CNY", masked)} <span style={{ color: s.artColor, fontWeight: 700 }}>({pct}%)</span>
              </span>
            </div>
          );
        })}
        {slices.length === 0 && <div style={{ color: "var(--muted)", fontSize: 13 }}>本月暂无支出分类</div>}
      </div>
    </div>
  );
};
