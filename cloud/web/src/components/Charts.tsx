import React, { useState } from "react";
import { formatMoney } from "../types/ledger";

export interface DailyPoint {
  day: string;
  amt: number;
}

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
  const h = 186;
  const padX = 24;
  const padY = 20;
  const maxVal = Math.max(...data.map((d) => d.amt), 1);
  const avgVal = data.reduce((s, d) => s + d.amt, 0) / data.length;

  const pts = data.map((d, i) => {
    const x = data.length === 1 ? w / 2 : padX + (i / (data.length - 1)) * (w - padX * 2);
    const y = h - padY - (d.amt / maxVal) * (h - padY * 2 - 12);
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
      ? `M ${pts[0].x - 30} ${h - padY} L ${pts[0].x} ${pts[0].y} L ${pts[0].x + 30} ${h - padY} Z`
      : `${linePath} L ${pts[pts.length - 1].x} ${h - padY} L ${pts[0].x} ${h - padY} Z`;

  const avgY = h - padY - (avgVal / maxVal) * (h - padY * 2 - 12);
  const active = hoverIdx !== null ? pts[hoverIdx] : pts[pts.length - 1];

  return (
    <div>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "baseline", marginBottom: 8 }}>
        <div className="num" style={{ fontSize: 20, fontWeight: 800 }}>
          {active ? formatMoney(active.amt, "CNY", masked) : "-"}
          <span style={{ fontSize: 12, fontWeight: 500, color: "var(--muted)", marginLeft: 8 }}>
            {active ? `${active.day} 日支出` : ""}
          </span>
        </div>
        <span className="badge num">日均 {formatMoney(avgVal, "CNY", masked)}</span>
      </div>

      <svg viewBox={`0 0 ${w} ${h}`} style={{ width: "100%", height: 175, overflow: "visible" }}>
        <defs>
          <linearGradient id="tidalAreaGrad" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="#0d9488" stopOpacity="0.34" />
            <stop offset="100%" stopColor="#1a56db" stopOpacity="0.02" />
          </linearGradient>
          <linearGradient id="tidalLineGrad" x1="0" y1="0" x2="1" y2="0">
            <stop offset="0%" stopColor="#1a56db" />
            <stop offset="100%" stopColor="#0d9488" />
          </linearGradient>
        </defs>

        <line
          x1={padX}
          y1={avgY}
          x2={w - padX}
          y2={avgY}
          stroke="var(--border-strong)"
          strokeDasharray="4 4"
          strokeWidth="1"
        />

        <path d={areaPath} fill="url(#tidalAreaGrad)" />
        {pts.length > 1 && (
          <path d={linePath} fill="none" stroke="url(#tidalLineGrad)" strokeWidth="3" strokeLinecap="round" />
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
              <rect x={p.x - 16} y={0} width={32} height={h} fill="transparent" />
              {pts.length <= 3 && (
                <rect
                  x={p.x - 12}
                  y={p.y}
                  width={24}
                  height={Math.max(4, h - padY - p.y)}
                  rx={6}
                  fill="url(#tidalLineGrad)"
                  opacity={isActive ? 0.9 : 0.45}
                />
              )}
              <circle
                cx={p.x}
                cy={p.y}
                r={isActive ? 5.5 : 3.5}
                fill="var(--surface)"
                stroke="#0d9488"
                strokeWidth={isActive ? 3 : 2}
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
  const cx = 74;
  const cy = 74;
  const circ = 2 * Math.PI * r;

  let accOffset = 0;
  const activeSlice = slices.find((s) => s.id === hoverId) || slices[0];

  return (
    <div style={{ display: "grid", gridTemplateColumns: "154px minmax(0, 1fr)", gap: 16, alignItems: "center" }}>
      <svg viewBox="0 0 148 148" style={{ width: 148, height: 148 }}>
        <circle cx={cx} cy={cy} r={r} fill="none" stroke="var(--bg-subtle)" strokeWidth="18" />
        {total > 0 &&
          slices.slice(0, 6).map((s) => {
            const frac = s.value / total;
            const dash = Math.max(0, frac * circ - 2.5);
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
                stroke={s.color}
                strokeWidth={isHover ? 21 : 17}
                strokeDasharray={`${dash} ${circ}`}
                strokeDashoffset={dashOffset}
                transform={`rotate(-90 ${cx} ${cy})`}
                style={{ cursor: "pointer", transition: "stroke-width 0.15s ease" }}
                onMouseEnter={() => setHoverId(s.id)}
                onMouseLeave={() => setHoverId(null)}
              />
            );
          })}
        <text x={cx} y={cy - 4} textAnchor="middle" fontSize="11" fill="var(--muted)" fontWeight="600">
          {activeSlice ? `${activeSlice.emoji} ${activeSlice.label}` : "本月合计"}
        </text>
        <text x={cx} y={cy + 16} textAnchor="middle" fontSize="14" fill="var(--text)" fontWeight="800" className="num">
          {activeSlice && total > 0
            ? `${Math.round((activeSlice.value / total) * 100)}%`
            : formatMoney(total, "CNY", masked)}
        </text>
      </svg>

      <div style={{ display: "flex", flexDirection: "column", gap: 9, minWidth: 0 }}>
        {slices.slice(0, 5).map((s) => {
          const pct = total > 0 ? Math.round((s.value / total) * 100) : 0;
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
                padding: "4px 6px",
                borderRadius: 8,
                background: hoverId === s.id ? "var(--surface-hover)" : "transparent",
              }}
            >
              <span style={{ display: "flex", alignItems: "center", gap: 7, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                <span style={{ width: 9, height: 9, borderRadius: 99, background: s.color, flexShrink: 0 }} />
                <span>{s.emoji}</span>
                <span>{s.label}</span>
              </span>
              <span className="num" style={{ fontWeight: 700, whiteSpace: "nowrap" }}>
                {formatMoney(s.value, "CNY", masked)} <span style={{ color: "var(--muted)", fontWeight: 500 }}>({pct}%)</span>
              </span>
            </div>
          );
        })}
        {slices.length === 0 && <div style={{ color: "var(--muted)", fontSize: 13 }}>本月暂无支出分类</div>}
      </div>
    </div>
  );
};
