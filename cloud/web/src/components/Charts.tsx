import React, { useState } from "react";
import { formatMoney } from "../types/ledger";

export interface DailyPoint {
  day: string;
  amt: number;
}

// Editorial muted Scandinavian/Fintech palette — harmonious & easy on the eyes
const HARMONIOUS_PALETTE = [
  "#146c63", // Deep Seafoam Teal
  "#3b6fb6", // Muted Cobalt
  "#d97757", // Warm Terracotta
  "#c9933b", // Ochre Amber
  "#6e63b8", // Soft Iris
  "#2e8b6e", // Sage Leaf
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
  const padX = 28;
  const padY = 24;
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
        <div className={`num privacy-blur ${masked ? "is-masked" : ""}`} style={{ fontSize: 21, fontWeight: 800 }}>
          {active ? formatMoney(active.amt, "CNY", false) : "-"}
          <span style={{ fontSize: 12, fontWeight: 600, color: "var(--primary)", marginLeft: 8 }}>
            {active ? `${active.day} 日支出` : ""}
          </span>
        </div>
        <span className="badge badge-primary num">日均 {formatMoney(avgVal, "CNY", masked)}</span>
      </div>

      <svg viewBox={`0 0 ${w} ${h}`} style={{ width: "100%", height: 178, overflow: "visible" }}>
        <defs>
          <linearGradient id="calmAreaGrad" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="var(--primary)" stopOpacity="0.24" />
            <stop offset="100%" stopColor="var(--primary)" stopOpacity="0.01" />
          </linearGradient>
        </defs>

        <line
          x1={padX}
          y1={avgY}
          x2={w - padX}
          y2={avgY}
          stroke="var(--border-strong)"
          strokeDasharray="4 4"
          strokeWidth="1.2"
        />

        {active && (
          <line
            x1={active.x}
            y1={padY - 8}
            x2={active.x}
            y2={h - padY}
            stroke="var(--primary)"
            strokeOpacity="0.28"
            strokeDasharray="3 3"
            strokeWidth="1.5"
            style={{ transition: "all 0.2s cubic-bezier(0.22, 1, 0.36, 1)" }}
          />
        )}

        <path d={areaPath} fill="url(#calmAreaGrad)" />
        {pts.length > 1 && (
          <path
            d={linePath}
            fill="none"
            stroke="var(--primary)"
            strokeWidth="3"
            strokeLinecap="round"
            strokeDasharray="1200"
            style={{ animation: "svgPathDraw 1s cubic-bezier(0.22, 1, 0.36, 1) forwards" }}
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
              <rect x={p.x - 20} y={0} width={40} height={h} fill="transparent" />
              {pts.length <= 4 && (
                <rect
                  x={p.x - 11}
                  y={p.y}
                  width={22}
                  height={Math.max(5, h - padY - p.y)}
                  rx={6}
                  fill="var(--primary)"
                  opacity={isActive ? 0.2 : 0.08}
                  style={{ transition: "opacity 0.2s ease" }}
                />
              )}
              {isActive && (
                <circle
                  cx={p.x}
                  cy={p.y}
                  r={10}
                  fill="var(--primary)"
                  opacity="0.22"
                  style={{ transformOrigin: `${p.x}px ${p.y}px`, animation: "beaconPulse 2.2s infinite" }}
                />
              )}
              <circle
                cx={p.x}
                cy={p.y}
                r={isActive ? 5.5 : 3.8}
                fill="var(--surface)"
                stroke="var(--primary)"
                strokeWidth={isActive ? 3 : 2.2}
                style={{ transition: "all 0.22s cubic-bezier(0.34, 1.56, 0.64, 1)" }}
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
  const r = 54;
  const cx = 80;
  const cy = 80;
  const circ = 2 * Math.PI * r;

  let accFrac = 0;
  const coloredSlices = slices.slice(0, 6).map((s, idx) => {
    const frac = total > 0 ? s.value / total : 0;
    const midAngle = (accFrac + frac / 2) * 2 * Math.PI - Math.PI / 2;
    const startFrac = accFrac;
    accFrac += frac;
    return {
      ...s,
      frac,
      startFrac,
      midAngle,
      tone: HARMONIOUS_PALETTE[idx % HARMONIOUS_PALETTE.length] || s.color,
    };
  });
  const activeSlice = coloredSlices.find((s) => s.id === hoverId) || coloredSlices[0];

  return (
    <div style={{ display: "grid", gridTemplateColumns: "164px minmax(0, 1fr)", gap: 16, alignItems: "center" }}>
      <svg viewBox="0 0 160 160" style={{ width: 160, height: 160, overflow: "visible" }}>
        <circle cx={cx} cy={cy} r={r} fill="none" stroke="var(--bg-subtle)" strokeWidth="17" />
        {total > 0 &&
          coloredSlices.map((s) => {
            const dash = Math.max(0, s.frac * circ - 2.5);
            const dashOffset = -(s.startFrac * circ);
            const isHover = hoverId === s.id;
            // Playful slice pop-out along its angular bisector on hover!
            const popDx = isHover ? Math.cos(s.midAngle) * 5.5 : 0;
            const popDy = isHover ? Math.sin(s.midAngle) * 5.5 : 0;
            return (
              <g
                key={s.id}
                transform={`translate(${popDx}, ${popDy})`}
                style={{ cursor: "pointer", transition: "transform 0.28s cubic-bezier(0.34, 1.56, 0.64, 1)" }}
                onMouseEnter={() => setHoverId(s.id)}
                onMouseLeave={() => setHoverId(null)}
              >
                <circle
                  cx={cx}
                  cy={cy}
                  r={r}
                  fill="none"
                  stroke={s.tone}
                  strokeWidth={isHover ? 20 : 16}
                  strokeDasharray={`${dash} ${circ}`}
                  strokeDashoffset={dashOffset}
                  transform={`rotate(-90 ${cx} ${cy})`}
                  style={{ transition: "stroke-width 0.24s cubic-bezier(0.34, 1.56, 0.64, 1)" }}
                />
              </g>
            );
          })}
        <text x={cx} y={cy - 5} textAnchor="middle" fontSize="11.5" fill="var(--muted)" fontWeight="600">
          {activeSlice ? `${activeSlice.emoji} ${activeSlice.label}` : "本月合计"}
        </text>
        <text x={cx} y={cy + 16} textAnchor="middle" fontSize="15" fill="var(--text)" fontWeight="800" className="num">
          {activeSlice && total > 0
            ? `${Math.round(activeSlice.frac * 100)}%`
            : formatMoney(total, "CNY", masked)}
        </text>
      </svg>

      <div style={{ display: "flex", flexDirection: "column", gap: 7, minWidth: 0 }}>
        {coloredSlices.slice(0, 5).map((s) => {
          const pct = total > 0 ? Math.round(s.frac * 100) : 0;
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
                transform: isHover ? "translateX(4px)" : "none",
                transition: "all 0.22s cubic-bezier(0.34, 1.56, 0.64, 1)",
              }}
            >
              <span style={{ display: "flex", alignItems: "center", gap: 7, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                <span style={{ width: 9, height: 9, borderRadius: 99, background: s.tone, flexShrink: 0 }} />
                <span>{s.emoji}</span>
                <span>{s.label}</span>
              </span>
              <span className={`num privacy-blur ${masked ? "is-masked" : ""}`} style={{ fontWeight: 700, whiteSpace: "nowrap" }}>
                {formatMoney(s.value, "CNY", false)} <span style={{ color: "var(--muted)", fontWeight: 500 }}>({pct}%)</span>
              </span>
            </div>
          );
        })}
        {slices.length === 0 && <div style={{ color: "var(--muted)", fontSize: 13 }}>本月暂无支出分类</div>}
      </div>
    </div>
  );
};

export const BudgetWaveTank: React.FC<{
  pct: number;
  spentText: string;
  limitText: string;
  masked: boolean;
}> = ({ pct, spentText, limitText, masked }) => {
  const clamped = Math.max(6, Math.min(100, pct));
  const waveColor = pct > 85 ? "var(--warn)" : "var(--primary)";
  return (
    <div className="wave-tank">
      <div className="wave-fill-wrap" style={{ height: `${clamped}%`, background: `color-mix(in srgb, ${waveColor} 14%, transparent)` }}>
        <svg viewBox="0 0 240 20" preserveAspectRatio="none" className="wave-svg">
          <path
            d="M0 10 Q 30 0, 60 10 T 120 10 T 180 10 T 240 10 L 240 20 L 0 20 Z"
            fill={waveColor}
            fillOpacity="0.22"
          />
        </svg>
      </div>
      <div style={{ position: "relative", zIndex: 1 }}>
        <div style={{ fontSize: 12, color: "var(--muted)", fontWeight: 600 }}>预算液位进度</div>
        <div className={`num privacy-blur ${masked ? "is-masked" : ""}`} style={{ fontSize: 16, fontWeight: 800, marginTop: 4 }}>
          {spentText} <span style={{ fontSize: 12, fontWeight: 500, color: "var(--muted)" }}>/ {limitText}</span>
        </div>
      </div>
      <div className="num" style={{ position: "relative", zIndex: 1, fontSize: 28, fontWeight: 800, color: waveColor }}>
        {pct}%
      </div>
    </div>
  );
};

export interface HeatmapDay {
  date: string; // YYYY-MM-DD
  dayNum: number;
  expense: number;
  count: number;
}

export const MonthlyHeatmap: React.FC<{
  selectedMonth: string;
  days: HeatmapDay[];
  selectedDate: string | null;
  onSelectDate: (date: string) => void;
  masked: boolean;
}> = ({ selectedMonth, days, selectedDate, onSelectDate, masked }) => {
  const [hoverDay, setHoverDay] = useState<HeatmapDay | null>(null);
  const [y, m] = selectedMonth.split("-").map(Number);
  const year = y || new Date().getFullYear();
  const month = (m || 1) - 1;
  const firstWeekday = (new Date(year, month, 1).getDay() + 6) % 7; // Mon = 0 .. Sun = 6
  const daysInMonth = new Date(year, month + 1, 0).getDate();

  const dayMap = new Map(days.map((d) => [d.dayNum, d]));
  const maxSpend = Math.max(...days.map((d) => d.expense), 1);

  const cells: Array<HeatmapDay | null> = [];
  for (let i = 0; i < firstWeekday; i++) cells.push(null);
  for (let d = 1; d <= daysInMonth; d++) {
    const iso = `${selectedMonth}-${String(d).padStart(2, "0")}`;
    cells.push(dayMap.get(d) || { date: iso, dayNum: d, expense: 0, count: 0 });
  }

  const active = hoverDay || (selectedDate ? days.find((d) => d.date === selectedDate) || null : null);

  const levelColor = (expense: number) => {
    if (expense <= 0) return "var(--surface-2)";
    const ratio = expense / maxSpend;
    if (ratio < 0.25) return "color-mix(in srgb, var(--primary) 20%, var(--surface-2))";
    if (ratio < 0.55) return "color-mix(in srgb, var(--primary) 46%, var(--surface-2))";
    if (ratio < 0.8) return "color-mix(in srgb, var(--primary) 75%, var(--surface-2))";
    return "var(--accent-warm)";
  };

  return (
    <div>
      <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: 12, gap: 10 }}>
        <div style={{ fontSize: 13, color: "var(--muted)" }}>
          {active ? (
            <span>
              <strong className="mono" style={{ color: "var(--text)" }}>{active.date}</strong>
              {" · "}
              <strong className="num" style={{ color: "var(--primary)" }}>
                {formatMoney(active.expense, "CNY", masked)}
              </strong>
              {` (${active.count} 笔，点击跳转筛选)`}
            </span>
          ) : (
            "悬停查看单日消费热力 · 点击格子跳至当日流水"
          )}
        </div>
        <div style={{ display: "flex", alignItems: "center", gap: 4, fontSize: 11, color: "var(--muted)" }}>
          <span>少</span>
          {[0, 0.2, 0.45, 0.7, 0.95].map((r, i) => (
            <span
              key={i}
              style={{
                width: 11,
                height: 11,
                borderRadius: 3,
                background: r === 0 ? "var(--surface-2)" : levelColor(r * maxSpend),
                border: "1px solid var(--border)",
              }}
            />
          ))}
          <span>多</span>
        </div>
      </div>

      <div className="heatmap-weekdays">
        {["一", "二", "三", "四", "五", "六", "日"].map((w) => (
          <div key={w}>{w}</div>
        ))}
      </div>

      <div className="heatmap-grid">
        {cells.map((cell, idx) => {
          if (!cell) return <div key={`pad-${idx}`} />;
          const isSel = selectedDate === cell.date;
          const isHigh = cell.expense / maxSpend >= 0.8 && cell.expense > 0;
          return (
            <button
              key={cell.date}
              type="button"
              className={`heatmap-cell ${isSel ? "active" : ""}`}
              style={{
                background: levelColor(cell.expense),
                color: isHigh || cell.expense / maxSpend >= 0.55 ? "#fff" : "var(--text)",
              }}
              onMouseEnter={() => setHoverDay(cell)}
              onMouseLeave={() => setHoverDay(null)}
              onClick={() => onSelectDate(cell.date)}
              title={`${cell.date}: ${formatMoney(cell.expense, "CNY", masked)} (${cell.count} 笔)`}
            >
              <span className="num">{cell.dayNum}</span>
            </button>
          );
        })}
      </div>
    </div>
  );
};
