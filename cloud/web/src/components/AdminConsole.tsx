import React, { useCallback, useEffect, useState } from "react";
import {
  Activity,
  Crown,
  Database,
  Fingerprint,
  KeyRound,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  ShieldOff,
  Trash2,
  UserCheck,
  UserPlus,
  Users,
  UserX,
} from "lucide-react";
import {
  adminAssignVault,
  adminCreateUser,
  adminDeleteUser,
  adminDeleteVault,
  adminResetUser2fa,
  adminUpdateSettings,
  adminUpdateUser,
  fetchAdminOverview,
  fetchAdminUsers,
  fetchAdminVaults,
  type AdminOverview,
  type CloudUser,
  type CloudVaultMeta,
  type UserRole,
} from "../lib/syncApi";

interface AdminConsoleProps {
  serverUrl: string;
  sessionToken: string;
  currentUserId: string;
  onNotify: (msg: string, err?: boolean) => void;
}

export const AdminConsole: React.FC<AdminConsoleProps> = ({
  serverUrl,
  sessionToken,
  currentUserId,
  onNotify,
}) => {
  const [overview, setOverview] = useState<AdminOverview | null>(null);
  const [users, setUsers] = useState<CloudUser[]>([]);
  const [vaults, setVaults] = useState<CloudVaultMeta[]>([]);
  const [busy, setBusy] = useState(false);

  const [newUsername, setNewUsername] = useState("");
  const [newDisplay, setNewDisplay] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [newRole, setNewRole] = useState<UserRole>("user");

  const reloadAll = useCallback(async () => {
    setBusy(true);
    try {
      const [ov, us, vs] = await Promise.all([
        fetchAdminOverview(serverUrl, sessionToken),
        fetchAdminUsers(serverUrl, sessionToken),
        fetchAdminVaults(serverUrl, sessionToken),
      ]);
      setOverview(ov);
      setUsers(us.users);
      setVaults(vs.vaults);
    } catch (e) {
      onNotify(e instanceof Error ? e.message : "加载管理后台失败", true);
    } finally {
      setBusy(false);
    }
  }, [serverUrl, sessionToken, onNotify]);

  useEffect(() => {
    void reloadAll();
  }, [reloadAll]);

  const handleCreateUser = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newUsername.trim() || newPassword.length < 6) {
      onNotify("用户名至少 3 位且登录密码至少 6 位", true);
      return;
    }
    setBusy(true);
    try {
      await adminCreateUser(serverUrl, sessionToken, {
        username: newUsername.trim(),
        displayName: newDisplay.trim() || undefined,
        password: newPassword,
        role: newRole,
      });
      setNewUsername("");
      setNewDisplay("");
      setNewPassword("");
      onNotify(`已创建${newRole === "admin" ? "管理员" : "普通用户"}账号`);
      await reloadAll();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "创建失败", true);
    } finally {
      setBusy(false);
    }
  };

  const toggleUserRole = async (u: CloudUser) => {
    const nextRole: UserRole = u.role === "admin" ? "user" : "admin";
    try {
      await adminUpdateUser(serverUrl, sessionToken, u.id, { role: nextRole });
      onNotify(`已将「${u.username}」调整为${nextRole === "admin" ? "管理员" : "普通用户"}`);
      await reloadAll();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "修改失败", true);
    }
  };

  const toggleUserDisabled = async (u: CloudUser) => {
    try {
      await adminUpdateUser(serverUrl, sessionToken, u.id, { disabled: !u.disabled });
      onNotify(`已${u.disabled ? "启用" : "停用"}账号「${u.username}」`);
      await reloadAll();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "操作失败", true);
    }
  };

  const resetUserPassword = async (u: CloudUser) => {
    const pwd = window.prompt(`为「${u.username}」设置新登录密码（至少 6 位；注意：端到端加密口令仍由用户端侧自行管理）：`);
    if (!pwd || pwd.length < 6) return;
    try {
      await adminUpdateUser(serverUrl, sessionToken, u.id, { resetPassword: pwd });
      onNotify(`已重置「${u.username}」的登录密码`);
      await reloadAll();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "重置失败", true);
    }
  };

  const removeUser = async (u: CloudUser) => {
    if (!window.confirm(`确认删除用户「${u.username}」？其名下密文账本将解除绑定并保留密文。`)) return;
    try {
      await adminDeleteUser(serverUrl, sessionToken, u.id);
      onNotify(`已删除账号「${u.username}」`);
      await reloadAll();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "删除失败", true);
    }
  };

  const toggleSetting = async (key: "allowSelfRegistration" | "autoDiscoverNewVaults", val: boolean) => {
    try {
      await adminUpdateSettings(serverUrl, sessionToken, { [key]: val });
      onNotify("系统策略已更新");
      await reloadAll();
    } catch (err) {
      onNotify(err instanceof Error ? err.message : "更新策略失败", true);
    }
  };

  const formatBytes = (b: number) => {
    if (b >= 1024 * 1024) return `${(b / (1024 * 1024)).toFixed(2)} MB`;
    if (b >= 1024) return `${(b / 1024).toFixed(1)} KB`;
    return `${b} B`;
  };

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 18 }}>
      <section className="card">
        <div className="card-head">
          <h3 className="card-title" style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <Crown size={18} color="var(--primary)" />
            系统管理控制台（零知识运维视图）
          </h3>
          <button type="button" className="btn" onClick={() => void reloadAll()} disabled={busy}>
            <RefreshCw size={14} /> 刷新数据
          </button>
        </div>

        <div className="badge badge-ok" style={{ marginBottom: 16, padding: "9px 12px", borderRadius: 12, width: "100%", justifyContent: "flex-start" }}>
          <ShieldCheck size={15} />
          管理员拥有普通用户的全部记账与洞察能力，并负责账号、配额、设备认领与策略治理；服务端完全不存储、不可触碰任何人的端到端加密口令。
        </div>

        {overview && (
          <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(170px, 1fr))", gap: 12 }}>
            <div className="admin-kpi">
              <div className="admin-kpi-label"><Users size={13} /> 注册账号数</div>
              <div className="admin-kpi-val num">{overview.stats.totalUsers}</div>
              <div className="admin-kpi-sub">管理员 {overview.stats.adminUsers} · 停用 {overview.stats.disabledUsers}</div>
            </div>
            <div className="admin-kpi">
              <div className="admin-kpi-label"><Database size={13} /> 云端密文库</div>
              <div className="admin-kpi-val num">{overview.stats.totalVaults}</div>
              <div className="admin-kpi-sub">历史快照 {overview.stats.totalSnapshots} 份</div>
            </div>
            <div className="admin-kpi">
              <div className="admin-kpi-label"><Activity size={13} /> 全站加密流水</div>
              <div className="admin-kpi-val num">{overview.stats.totalEntries}</div>
              <div className="admin-kpi-sub">密文占用 {formatBytes(overview.stats.totalCipherBytes)}</div>
            </div>
            <div className="admin-kpi">
              <div className="admin-kpi-label"><ShieldAlert size={13} /> 同步与注册策略</div>
              <div style={{ display: "flex", flexDirection: "column", gap: 6, marginTop: 8, fontSize: 12.5 }}>
                <label style={{ display: "flex", alignItems: "center", gap: 6, cursor: "pointer" }}>
                  <input
                    type="checkbox"
                    checked={overview.settings.allowSelfRegistration}
                    onChange={(e) => void toggleSetting("allowSelfRegistration", e.target.checked)}
                  />
                  允许普通用户自助注册
                </label>
                <label style={{ display: "flex", alignItems: "center", gap: 6, cursor: "pointer" }}>
                  <input
                    type="checkbox"
                    checked={overview.settings.autoDiscoverNewVaults}
                    onChange={(e) => void toggleSetting("autoDiscoverNewVaults", e.target.checked)}
                  />
                  有新库/新版本自动发现同步
                </label>
              </div>
            </div>
          </div>
        )}
      </section>

      <div className="grid-2">
        <section className="card">
          <div className="card-head">
            <h3 className="card-title"><UserPlus size={16} style={{ verticalAlign: "-2px", marginRight: 6 }} />账号管理 ({users.length})</h3>
          </div>

          <form onSubmit={handleCreateUser} style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr auto auto", gap: 8, marginBottom: 14 }}>
            <input className="input" value={newUsername} onChange={(e) => setNewUsername(e.target.value)} placeholder="用户名 (3+位)" />
            <input className="input" value={newDisplay} onChange={(e) => setNewDisplay(e.target.value)} placeholder="昵称" />
            <input className="input" type="password" value={newPassword} onChange={(e) => setNewPassword(e.target.value)} placeholder="登录密码 (6+位)" />
            <select className="select" value={newRole} onChange={(e) => setNewRole(e.target.value as UserRole)}>
              <option value="user">普通用户</option>
              <option value="admin">管理员</option>
            </select>
            <button type="submit" className="btn btn-primary" disabled={busy}>新建</button>
          </form>

          <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
            {users.map((u) => {
              const isSelf = u.id === currentUserId;
              return (
                <div key={u.id} className="ledger-row" style={{ cursor: "default", opacity: u.disabled ? 0.65 : 1 }}>
                  <div style={{ minWidth: 0 }}>
                    <div className="ledger-title" style={{ display: "flex", alignItems: "center", gap: 6 }}>
                      <span>{u.displayName}</span>
                      <span className="mono" style={{ fontSize: 12, color: "var(--muted)" }}>@{u.username}</span>
                      <span className={`badge ${u.role === "admin" ? "badge-primary" : ""}`}>
                        {u.role === "admin" ? "管理员" : "普通用户"}
                      </span>
                      {u.totpEnabled && <span className="badge badge-ok">2FA</span>}
                      {(u.passkeyCount || 0) > 0 && (
                        <span className="badge badge-primary">
                          <Fingerprint size={11} /> ×{u.passkeyCount}
                        </span>
                      )}
                      {isSelf && <span className="badge badge-ok">当前</span>}
                      {u.disabled && <span className="badge badge-warn">已停用</span>}
                    </div>
                    <div className="ledger-meta">
                      <span>默认账本 <strong className="mono">{u.defaultVaultId}</strong></span>
                      <span>· 名下 {u.vaultCount || 0}/{u.maxVaults} 库</span>
                      {u.lastLoginAt && <span className="mono">· {u.lastLoginAt.slice(0, 16).replace("T", " ")}</span>}
                    </div>
                  </div>
                  {!isSelf && (
                    <div style={{ display: "flex", gap: 6, flexShrink: 0 }}>
                      <button type="button" className="btn" style={{ padding: "5px 9px", fontSize: 12 }} onClick={() => void toggleUserRole(u)} title="切换角色">
                        <Crown size={13} />
                      </button>
                      <button type="button" className="btn" style={{ padding: "5px 9px", fontSize: 12 }} onClick={() => void resetUserPassword(u)} title="重置登录密码">
                        <KeyRound size={13} />
                      </button>
                      {u.totpEnabled && (
                        <button
                          type="button"
                          className="btn"
                          style={{ padding: "5px 9px", fontSize: 12 }}
                          title="重置该用户 2FA（找回锁定账号）"
                          onClick={() => {
                            if (!window.confirm(`确认关闭「${u.username}」的 2FA 两步验证？`)) return;
                            void adminResetUser2fa(serverUrl, sessionToken, u.id).then(() => {
                              onNotify(`已重置「${u.username}」的 2FA`);
                              return reloadAll();
                            });
                          }}
                        >
                          <ShieldOff size={13} />
                        </button>
                      )}
                      <button type="button" className="btn" style={{ padding: "5px 9px", fontSize: 12 }} onClick={() => void toggleUserDisabled(u)} title={u.disabled ? "启用" : "停用"}>
                        {u.disabled ? <UserCheck size={13} /> : <UserX size={13} />}
                      </button>
                      <button type="button" className="btn btn-danger" style={{ padding: "5px 9px", fontSize: 12 }} onClick={() => void removeUser(u)} title="删除账号">
                        <Trash2 size={13} />
                      </button>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </section>

        <section className="card">
          <div className="card-head">
            <h3 className="card-title"><Database size={16} style={{ verticalAlign: "-2px", marginRight: 6 }} />全站加密账本 ({vaults.length})</h3>
          </div>
          <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
            {vaults.map((v) => (
              <div key={v.vaultId} className="ledger-row" style={{ cursor: "default" }}>
                <div style={{ minWidth: 0 }}>
                  <div className="ledger-title">
                    <span className="mono">{v.vaultId}</span>
                    <span className="badge badge-primary num" style={{ marginLeft: 8 }}>v{v.version}</span>
                  </div>
                  <div className="ledger-meta">
                    <span className="num">{v.entryCount} 笔 · {formatBytes(v.cipherBytes)}</span>
                    <span>· {v.clientDevice || "client"}</span>
                    <span className="mono">· {v.updatedAt.slice(5, 16).replace("T", " ")}</span>
                  </div>
                </div>
                <div style={{ display: "flex", gap: 6, alignItems: "center" }}>
                  <select
                    className="inline-cat-pill"
                    value={v.ownerUserId}
                    onChange={(e) => {
                      const nextOwner = e.target.value;
                      void adminAssignVault(serverUrl, sessionToken, v.vaultId, nextOwner).then(() => {
                        onNotify(`已更新「${v.vaultId}」归属`);
                        return reloadAll();
                      });
                    }}
                  >
                    <option value="">未认领（新设备）</option>
                    {users.map((u) => (
                      <option key={u.id} value={u.id}>@{u.username}</option>
                    ))}
                  </select>
                  <button
                    type="button"
                    className="btn btn-danger"
                    style={{ padding: "5px 9px", fontSize: 12 }}
                    onClick={() => {
                      if (!window.confirm(`确认永久删除云端密文库「${v.vaultId}」？`)) return;
                      void adminDeleteVault(serverUrl, sessionToken, v.vaultId).then(() => {
                        onNotify(`已清理「${v.vaultId}」`);
                        return reloadAll();
                      });
                    }}
                  >
                    <Trash2 size={13} />
                  </button>
                </div>
              </div>
            ))}
            {vaults.length === 0 && (
              <div style={{ textAlign: "center", padding: 28, color: "var(--muted)", fontSize: 13 }}>
                云端暂无加密账本
              </div>
            )}
          </div>
        </section>
      </div>

      <section className="card">
        <div className="card-head">
          <h3 className="card-title">最近运维审计日志</h3>
          <span className="badge">{overview?.auditLogs.length || 0} 条</span>
        </div>
        <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(280px, 1fr))", gap: 8 }}>
          {(overview?.auditLogs || []).slice(0, 12).map((log) => (
            <div key={log.id} style={{ padding: "9px 12px", borderRadius: 12, background: "var(--surface-2)", border: "1px solid var(--border)", fontSize: 12.5 }}>
              <div style={{ display: "flex", justifyContent: "space-between", marginBottom: 3 }}>
                <strong>{log.action}</strong>
                <span className="mono" style={{ color: "var(--muted)", fontSize: 11 }}>{log.ts.slice(5, 19).replace("T", " ")}</span>
              </div>
              <div style={{ color: "var(--muted)" }}>
                操作者 <strong style={{ color: "var(--text)" }}>{log.actor}</strong> → <span className="mono">{log.target}</span>
              </div>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
};
