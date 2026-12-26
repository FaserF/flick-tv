import React, { useMemo, useState } from 'react';
import type { NotificationEnvelope, NotificationSource, NotificationTab, NotifyAction } from '../types';

export interface NotificationCenterDrawerProps {
  open: boolean;
  items: NotificationEnvelope[];
  onClose: () => void;
  onAction?: (env: NotificationEnvelope, action: NotifyAction) => void;
  onDismiss?: (env: NotificationEnvelope) => void;
  onRestore?: (env: NotificationEnvelope) => void;
  onSendDraft?: (env: NotificationEnvelope, text: string) => void;
  onApproveReflex?: (env: NotificationEnvelope, approved: boolean) => void;
}

const TABS: Array<{ id: NotificationTab; label: string }> = [
  { id: 'active', label: 'Active' },
  { id: 'digest', label: 'AI Drafts & Digest' },
  { id: 'snoozed', label: 'Snoozed' },
  { id: 'dismissed', label: 'Dismissed 7d' },
];

export function NotificationCenterDrawer({
  open, items, onClose, onAction, onDismiss, onRestore, onSendDraft, onApproveReflex,
}: NotificationCenterDrawerProps): React.ReactElement | null {
  const [tab, setTab] = useState<NotificationTab>('active');
  const [source, setSource] = useState<NotificationSource | 'all'>('all');

  const visible = useMemo(() => {
    return items.filter((item) => {
      if (source !== 'all' && (item.source ?? 'native') !== source) return false;
      const st = item.sync_state ?? 'active';
      if (tab === 'active') return st === 'active';
      if (tab === 'digest') return st === 'ai_digest' || Boolean(item.ai_draft_reply) || Boolean(item.ai_reflex_prompt);
      if (tab === 'snoozed') return st === 'snoozed';
      return st === 'dismissed_ai' || st === 'dismissed_user';
    });
  }, [items, source, tab]);

  if (!open) return null;

  return (
    <div style={{ position: 'fixed', inset: 0, zIndex: 9990, background: 'rgba(2, 6, 23, 0.55)', display: 'flex', justifyContent: 'flex-end' }} onClick={onClose}>
      <aside
        role="dialog"
        aria-label="Notification Center"
        onClick={(e) => e.stopPropagation()}
        style={{
          width: 'min(460px, 100vw)', height: '100%', padding: 18, overflowY: 'auto',
          background: 'rgba(10, 15, 26, 0.96)', backdropFilter: 'blur(24px)',
          borderLeft: '1px solid rgba(255,255,255,0.12)', color: '#F1F5F9',
          display: 'flex', flexDirection: 'column', gap: 12,
        }}
      >
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
          <h2 style={{ margin: 0, fontSize: 18, fontWeight: 700 }}>Notification Center</h2>
          <button type="button" onClick={onClose} style={{ background: 'rgba(255,255,255,0.08)', border: 'none', color: '#F1F5F9', borderRadius: 10, padding: '6px 12px', cursor: 'pointer' }}>Close</button>
        </div>
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {TABS.map((t) => (
            <button key={t.id} type="button" onClick={() => setTab(t.id)} style={{
              padding: '6px 10px', borderRadius: 999, fontSize: 12, fontWeight: 600, cursor: 'pointer',
              background: tab === t.id ? '#38BDF8' : 'rgba(255,255,255,0.08)',
              color: tab === t.id ? '#0B1220' : '#CBD5E1', border: 'none',
            }}>{t.label}</button>
          ))}
        </div>
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
          {(['all', 'native', 'ha', 'windows', 'redroid', 'wellbeing'] as const).map((s) => (
            <button key={s} type="button" onClick={() => setSource(s)} style={{
              padding: '4px 9px', borderRadius: 999, fontSize: 11, cursor: 'pointer',
              background: source === s ? 'rgba(56,189,248,0.22)' : 'transparent',
              color: source === s ? '#38BDF8' : '#94A3B8',
              border: `1px solid ${source === s ? '#38BDF8' : 'rgba(255,255,255,0.14)'}`,
            }}>{s === 'all' ? 'All' : s.toUpperCase()}</button>
          ))}
        </div>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          {visible.length === 0 ? (
            <div style={{ color: '#94A3B8', fontSize: 13, padding: '24px 0', textAlign: 'center' }}>No notifications in this tab.</div>
          ) : visible.map((env) => {
            const isReadOnly = env.source_capabilities?.access_mode === 'read_only';
            const canExecuteActions = !isReadOnly && env.source_capabilities?.can_execute_actions !== false;
            const canReply = !isReadOnly && env.source_capabilities?.can_inline_reply !== false;
            return (
            <div key={env.mesh_dedup_key ?? env.id} style={{ padding: 14, borderRadius: 16, background: 'rgba(22, 31, 48, 0.85)', border: '1px solid rgba(255,255,255,0.1)' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap', fontSize: 10.5, fontWeight: 700, color: '#38BDF8', letterSpacing: 0.5, marginBottom: 4 }}>
                <span>{(env.source ?? 'native').toUpperCase()}{env.badge ? ` · ${env.badge}` : ''}{env.sync_state === 'dismissed_ai' ? ' · AI SOFT-DISMISSED' : ''}</span>
                {isReadOnly ? (
                  <span style={{ padding: '1px 6px', borderRadius: 999, fontSize: 9.5, fontWeight: 700, background: 'rgba(245,158,11,0.18)', color: '#FBBF24', border: '1px solid rgba(245,158,11,0.45)' }}>READ-ONLY</span>
                ) : null}
              </div>
              {env.title ? <div style={{ fontWeight: 700, fontSize: 14, marginBottom: 2 }}>{env.title}</div> : null}
              <div style={{ fontSize: 13, color: '#CBD5E1' }}>{env.message}</div>
              {env.ai_draft_reply ? (
                <div style={{ marginTop: 8, padding: 8, borderRadius: 10, background: 'rgba(167,139,250,0.12)', fontSize: 12 }}>
                  <div style={{ color: '#C4B5FD', fontWeight: 600 }}>AI Draft (review before sending)</div>
                  <div style={{ marginTop: 2 }}>{env.ai_draft_reply.text}</div>
                  {canReply ? (
                    <button type="button" onClick={() => onSendDraft?.(env, env.ai_draft_reply!.text)} style={{ marginTop: 6, padding: '4px 10px', borderRadius: 8, background: '#A78BFA', color: '#0B1220', fontWeight: 700, border: 'none', cursor: 'pointer', fontSize: 11 }}>Send Draft</button>
                  ) : null}
                </div>
              ) : null}
              {env.ai_reflex_prompt ? (
                <div style={{ marginTop: 8, padding: 8, borderRadius: 10, background: 'rgba(251,191,36,0.12)', fontSize: 12, display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                  <span>{env.ai_reflex_prompt.question}</span>
                  <div style={{ display: 'flex', gap: 4 }}>
                    <button type="button" onClick={() => onApproveReflex?.(env, true)} style={{ padding: '4px 8px', borderRadius: 8, background: '#10B981', color: '#0B1220', fontWeight: 700, border: 'none', cursor: 'pointer', fontSize: 11 }}>Allow</button>
                    <button type="button" onClick={() => onApproveReflex?.(env, false)} style={{ padding: '4px 8px', borderRadius: 8, background: 'rgba(255,255,255,0.1)', color: '#F1F5F9', border: 'none', cursor: 'pointer', fontSize: 11 }}>No</button>
                  </div>
                </div>
              ) : null}
              <div style={{ display: 'flex', gap: 6, marginTop: 10, flexWrap: 'wrap' }}>
                {tab === 'dismissed' ? (
                  <button type="button" onClick={() => onRestore?.(env)} style={{ padding: '5px 10px', borderRadius: 8, background: '#38BDF8', color: '#0B1220', fontWeight: 700, border: 'none', cursor: 'pointer', fontSize: 12 }}>Restore</button>
                ) : (
                  <>
                    {canExecuteActions ? (env.actions ?? []).slice(0, 2).map((act) => (
                      <button key={act.id} type="button" onClick={() => onAction?.(env, act)} style={{ padding: '5px 10px', borderRadius: 8, background: 'rgba(56,189,248,0.2)', color: '#F1F5F9', border: '1px solid #38BDF8', cursor: 'pointer', fontSize: 12 }}>{act.label}</button>
                    )) : null}
                    <button type="button" onClick={() => onDismiss?.(env)} style={{ padding: '5px 10px', borderRadius: 8, background: 'rgba(255,255,255,0.08)', color: '#CBD5E1', border: 'none', cursor: 'pointer', fontSize: 12 }}>{isReadOnly ? 'Archive' : 'Dismiss'}</button>
                  </>
                )}
              </div>
            </div>
            );
          })}
        </div>
      </aside>
    </div>
  );
}
