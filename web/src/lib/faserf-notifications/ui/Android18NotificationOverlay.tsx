import React, { useEffect, useRef, useState } from 'react';
import type { NotificationEnvelope, NotifyAction } from '../types';

export interface Android18OverlayProps {
  envelope: NotificationEnvelope | null;
  onAction?: (envelope: NotificationEnvelope, action: NotifyAction) => void;
  onDismiss?: (envelope: NotificationEnvelope) => void;
  onReply?: (envelope: NotificationEnvelope, text: string) => void;
}

/**
 * Android 18 Beta 1-inspired Live Update pill, rich card, and hold-to-dismiss
 * `critical_overlay` break modal mirroring `@faserf/notifications@11.2.0`.
 */
export function Android18NotificationOverlay({ envelope, onAction, onDismiss, onReply }: Android18OverlayProps): React.ReactElement | null {
  const [holdPct, setHoldPct] = useState(0);
  const [replyText, setReplyText] = useState('');
  const holdTimer = useRef<number | null>(null);

  useEffect(() => {
    setHoldPct(0);
    setReplyText('');
  }, [envelope?.id]);

  useEffect(() => {
    return () => {
      if (holdTimer.current) window.clearInterval(holdTimer.current);
    };
  }, []);

  useEffect(() => {
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === 'Escape' && envelope) onDismiss?.(envelope);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [envelope, onDismiss]);

  if (!envelope) return null;
  const accent = envelope.accent_hex || (envelope.triage_tier === 'critical' ? 'var(--faserf-err)' : envelope.triage_tier === 'urgent' ? 'var(--faserf-warn)' : 'var(--faserf-accent)');
  const isCritical = envelope.escalation?.tier === 'critical_overlay';
  const isNagging = envelope.escalation?.tier === 'nagging';
  const holdMs = envelope.escalation?.hold_to_dismiss_ms ?? 0;
  const hasInlineReply = (envelope.actions ?? []).some((a) => a.is_inline_reply);
  const progress = envelope.live_card?.progress ?? null;

  const startHold = () => {
    if (holdMs <= 0) {
      onDismiss?.(envelope);
      return;
    }
    if (holdTimer.current) window.clearInterval(holdTimer.current);
    const started = Date.now();
    holdTimer.current = window.setInterval(() => {
      const pct = Math.min(100, Math.round(((Date.now() - started) / holdMs) * 100));
      setHoldPct(pct);
      if (pct >= 100) {
        if (holdTimer.current) window.clearInterval(holdTimer.current);
        holdTimer.current = null;
        onDismiss?.(envelope);
      }
    }, 40);
  };

  const stopHold = () => {
    if (holdTimer.current) window.clearInterval(holdTimer.current);
    holdTimer.current = null;
    setHoldPct(0);
  };

  if (envelope.silent && !isCritical) {
    return (
      <div
        role="status"
        style={{
          position: 'fixed', top: 16, right: 16, zIndex: 9999,
          display: 'inline-flex', alignItems: 'center', gap: 8,
          padding: '8px 16px', borderRadius: 999,
          background: 'color-mix(in oklch, var(--faserf-surface) 92%, transparent)',
          border: `1px solid color-mix(in oklch, ${accent} 55%, transparent)`, color: 'var(--faserf-text)', fontSize: 13,
          boxShadow: 'var(--faserf-shadow-spatial-card)',
        }}
      >
        {envelope.badge ? <span style={{ color: accent, fontWeight: 700, fontSize: 11 }}>{envelope.badge}</span> : null}
        <span>{envelope.title || envelope.message}</span>
        {envelope.live_card?.status_text ? <span style={{ opacity: 0.7 }}>{envelope.live_card.status_text}</span> : null}
      </div>
    );
  }

  const card = (
    <div
      role={isCritical ? 'alertdialog' : 'status'}
      aria-modal={isCritical ? 'true' : undefined}
      style={{
        width: isCritical ? 'min(440px, 92vw)' : 'min(380px, 92vw)',
        borderRadius: 24, padding: 18,
        background: 'color-mix(in oklch, var(--faserf-surface) 95%, transparent)',
        border: `1.5px solid color-mix(in oklch, ${accent} ${isNagging || isCritical ? '92%' : '55%'}, transparent)`,
        color: 'var(--faserf-text)', boxShadow: 'var(--faserf-shadow-spatial-hero)',
      }}
    >
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, marginBottom: 6 }}>
        <span style={{ fontSize: 11, fontWeight: 700, letterSpacing: 0.6, color: accent, textTransform: 'uppercase' }}>
          {(envelope.source ?? 'native').toUpperCase()}{envelope.badge ? ` · ${envelope.badge}` : ''}
        </span>
        {!isCritical && (
          <button type="button" onClick={() => onDismiss?.(envelope)} style={{ background: 'transparent', border: 'none', color: 'var(--faserf-text-muted)', cursor: 'pointer', fontSize: 16 }} aria-label="Dismiss">×</button>
        )}
      </div>
      {envelope.title ? <div style={{ fontSize: 16, fontWeight: 700, marginBottom: 4 }}>{envelope.title}</div> : null}
      <div style={{ fontSize: 13.5, color: 'var(--faserf-text-muted)', lineHeight: 1.45 }}>{envelope.message}</div>
      {envelope.media_url ? (
        <img src={envelope.media_url} alt="" style={{ width: '100%', aspectRatio: '16 / 9', maxHeight: 180, objectFit: 'cover', borderRadius: 14, marginTop: 10 }} />
      ) : null}
      {progress !== null ? (
        <div style={{ height: 6, borderRadius: 999, background: 'var(--faserf-surface-3)', marginTop: 10, overflow: 'hidden' }}>
          <div style={{ width: `${Math.min(100, Math.max(0, progress))}%`, height: '100%', background: accent, borderRadius: 999 }} />
        </div>
      ) : null}
      {hasInlineReply ? (
        <div style={{ display: 'flex', gap: 6, marginTop: 10 }}>
          <input
            aria-label="Reply"
            value={replyText}
            onChange={(e) => setReplyText(e.target.value)}
            placeholder="Reply…"
            style={{ flex: 1, borderRadius: 12, padding: '6px 10px', background: 'var(--faserf-surface-2)', border: '1px solid var(--faserf-border-strong)', color: 'var(--faserf-text)', fontSize: 13 }}
          />
          <button
            type="button"
            disabled={!replyText.trim()}
            onClick={() => { onReply?.(envelope, replyText.trim()); setReplyText(''); }}
            style={{ borderRadius: 12, padding: '6px 12px', background: accent, color: 'var(--faserf-on-accent)', fontWeight: 700, border: 'none', cursor: 'pointer' }}
          >Send</button>
        </div>
      ) : null}
      <div style={{ display: 'flex', gap: 8, marginTop: 12, flexWrap: 'wrap' }}>
        {(envelope.actions ?? []).slice(0, 3).map((act) => (
          <button
            key={act.id}
            type="button"
            onClick={() => onAction?.(envelope, act)}
            style={{
              flex: 1, padding: '8px 12px', borderRadius: 14, fontWeight: 600, fontSize: 13, cursor: 'pointer',
              background: act.destructive ? 'var(--faserf-err-soft)' : `color-mix(in oklch, ${accent} 18%, transparent)`,
              border: `1px solid ${act.destructive ? 'var(--faserf-err)' : accent}`, color: 'var(--faserf-text)',
            }}
          >{act.label}</button>
        ))}
        {isCritical ? (
          <button
            type="button"
            onPointerDown={startHold}
            onPointerUp={stopHold}
            onPointerLeave={stopHold}
            onPointerCancel={stopHold}
            onKeyDown={(e) => {
              if ((e.key === 'Enter' || e.key === ' ') && !e.repeat) {
                e.preventDefault();
                startHold();
              } else if (e.key === 'Escape') {
                stopHold();
                onDismiss?.(envelope);
              }
            }}
            onKeyUp={(e) => {
              if (e.key === 'Enter' || e.key === ' ') stopHold();
            }}
            style={{
              flex: 1, padding: '8px 12px', borderRadius: 14, fontWeight: 700, fontSize: 13, cursor: 'pointer',
              background: `linear-gradient(90deg, ${accent} ${holdPct}%, var(--faserf-surface-2) ${holdPct}%)`,
              border: `1px solid ${accent}`, color: 'var(--faserf-text)',
            }}
          >{holdMs > 0 ? `Hold (${Math.ceil(holdMs / 1000)}s)` : 'Dismiss'}</button>
        ) : null}
      </div>
    </div>
  );

  if (isCritical) {
    return (
      <div style={{ position: 'fixed', inset: 0, zIndex: 10000, background: 'var(--faserf-overlay)', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        {card}
      </div>
    );
  }
  return <div style={{ position: 'fixed', top: 16, right: 16, zIndex: 9999 }}>{card}</div>;
}
