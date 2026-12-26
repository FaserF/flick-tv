// SPDX-License-Identifier: GPL-3.0-only
// Built-in autonomous_assistant plugin: Action Loop Assistant (schema v2.0)

var DEADLINE_RE = /\b(deadline|due\s+(?:by|on|tomorrow|today)|submit\s+by|expires?\s+(?:on|in|tomorrow)|frist|fällig|abgabe\s+bis|bis\s+(?:morgen|freitag|montag|dienstag|mittwoch|donnerstag|samstag|sonntag))\b/i;
var APPOINTMENT_RE = /\b(appointment|meeting|calendar|interview|doctor|dentist|call\s+at|termin|besprechung|arzttermin|kalender|einladung)\b/i;
var FOLLOWUP_RE = /\b(follow\s*up|remind\s+me|get\s+back\s+to|please\s+reply|call\s+back|don['’]t\s+forget|zurückrufen|rückmeldung|erinnern|nachfassen|nicht\s+vergessen)\b/i;
var TIME_HINT_RE = /\b(\d{1,2}:\d{2}(?:\s*[ap]m)?|\d{1,2}\s*[ap]m)\b/i;
var DATE_HINT_RE = /\b(\d{4}-\d{2}-\d{2}|\d{1,2}\.\d{1,2}\.(?:\d{2,4})?|today|tomorrow|monday|tuesday|wednesday|thursday|friday|saturday|sunday|heute|morgen|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonntag)\b/i;
var UNSAFE_ACTION_RE = /\b(unlock|disarm|alarm_off|delete|wipe|transfer|payment|pay|send_message|open_garage)\b/i;

var SAFE_ROUTINE_ALLOWLIST = {
  set_dnd_focus: { target: 'phone', destructive: false },
  set_quiet_hours: { target: 'phone', destructive: false },
  announce_reminder: { target: 'home_assistant', destructive: false },
  dim_lights_movie: { target: 'home_assistant', destructive: false },
  preheat_thermostat_eco: { target: 'home_assistant', destructive: false },
  create_calendar_draft: { target: 'phone', destructive: false }
};

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _text(ctx) {
  var title = (ctx && ctx.title) ? String(ctx.title) : '';
  var body = (ctx && ctx.body) ? String(ctx.body) : '';
  return (title + ' ' + body).trim();
}

function _extractHint(re, text) {
  var m = re.exec(text);
  return (m && m[1]) ? m[1] : null;
}

function _suggestRoutine(loops, content) {
  if (!loops.length) return null;
  var low = content.toLowerCase();
  var i;
  for (i = 0; i < loops.length; i++) {
    if (loops[i].kind === 'appointment' && /\b(appointment|meeting|interview|doctor|dentist|call|termin|besprechung|arzt|arzttermin)\b/.test(low)) {
      return {
        routine_id: 'set_dnd_focus',
        target: 'phone',
        requires_approval: false,
        safe: true,
        reason: 'Focus mode during upcoming appointment'
      };
    }
  }
  if (/\b(movie|film|cinema|bedtime|sleep|schlaf)\b/.test(low)) {
    return {
      routine_id: 'dim_lights_movie',
      target: 'home_assistant',
      requires_approval: false,
      safe: true,
      reason: 'Dim lights for scheduled media or bedtime event'
    };
  }
  return {
    routine_id: 'announce_reminder',
    target: 'home_assistant',
    requires_approval: false,
    safe: true,
    reason: 'Queue gentle reminder for extracted action loop'
  };
}

function onNotificationTriage(ctx) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { action: 'pass', handled: false, reason: 'disabled' };
  }
  var content = _text(ctx);
  if (!content) {
    return { action: 'pass', handled: false, reason: 'empty_text' };
  }

  var timeHint = _extractHint(TIME_HINT_RE, content);
  var dateHint = _extractHint(DATE_HINT_RE, content);
  var loops = [];

  if (opts.extract_deadlines !== false && DEADLINE_RE.test(content)) {
    loops.push({ kind: 'deadline', date_hint: dateHint, time_hint: timeHint, summary: content.slice(0, 140) });
  }
  if (opts.extract_appointments !== false && APPOINTMENT_RE.test(content)) {
    loops.push({ kind: 'appointment', date_hint: dateHint, time_hint: timeHint, summary: content.slice(0, 140) });
  }
  if (opts.extract_followups !== false && FOLLOWUP_RE.test(content)) {
    loops.push({ kind: 'follow_up', date_hint: dateHint, time_hint: timeHint, summary: content.slice(0, 140) });
  }

  if (!loops.length) {
    return { action: 'pass', handled: false, reason: 'no_action_loop' };
  }

  var routine = (opts.allow_safe_routines !== false) ? _suggestRoutine(loops, content) : null;
  if (routine && ctx && ctx.learned_preferences && ctx.learned_preferences.denied_routines) {
    if (ctx.learned_preferences.denied_routines[routine.routine_id]) {
      routine.requires_approval = true;
    }
  }

  return {
    action: 'extract_action_loop',
    handled: true,
    loops: loops,
    routine_suggestion: routine,
    confidence: (dateHint || timeHint) ? 0.9 : 0.78
  };
}

function onAssistantJob(job, ctx) {
  var kind = (job && job.kind) ? String(job.kind) : '';
  var opts = _opts(ctx);

  if (kind === 'run_safe_routine') {
    if (opts.allow_safe_routines === false) {
      return { ok: false, error: 'safe_routines_disabled' };
    }
    var routineId = (job && job.routine_id) ? String(job.routine_id) : '';
    if (!routineId || UNSAFE_ACTION_RE.test(routineId)) {
      return { ok: false, requires_approval: true, error: 'unsafe_routine_blocked', routine_id: routineId };
    }
    var spec = SAFE_ROUTINE_ALLOWLIST[routineId];
    if (!spec || spec.destructive !== false) {
      return { ok: false, requires_approval: true, error: 'routine_not_allowlisted', routine_id: routineId };
    }
    return {
      ok: true,
      job: kind,
      routine_id: routineId,
      target: spec.target,
      executed: true,
      requires_approval: false
    };
  }

  if (kind === 'check_open_loops') {
    var items = (job && Array.isArray(job.loops)) ? job.loops : [];
    var nowMs = (ctx && typeof ctx.now_ms === 'number') ? ctx.now_ms : Date.now();
    var open = items.filter(function (item) { return item && item.status !== 'done' && item.status !== 'dismissed'; });
    var overdue = open.filter(function (item) {
      return typeof item.due_at_ms === 'number' && nowMs >= item.due_at_ms;
    });
    return { ok: true, job: kind, open_count: open.length, overdue_count: overdue.length, overdue: overdue };
  }

  if (kind === 'complete_loop') {
    return {
      ok: true,
      job: kind,
      loop_id: (job && job.loop_id) ? String(job.loop_id) : null,
      status: 'done'
    };
  }

  return { ok: false, error: 'Unsupported assistant job: ' + kind };
}

function onReflexFeedback(feedback) {
  var decision = (feedback && feedback.decision) ? String(feedback.decision) : '';
  var routineId = (feedback && feedback.routine_id) ? String(feedback.routine_id) : null;
  var loopId = (feedback && feedback.loop_id) ? String(feedback.loop_id) : null;

  if (decision === 'approve_routine') {
    return { ok: true, action: 'allow_routine', routine_id: routineId };
  }
  if (decision === 'deny_routine') {
    return { ok: true, action: 'require_approval_for_routine', routine_id: routineId };
  }
  if (decision === 'snooze_loop') {
    return {
      ok: true,
      action: 'snooze_loop',
      loop_id: loopId,
      snooze_minutes: (feedback && typeof feedback.snooze_minutes === 'number') ? feedback.snooze_minutes : 60
    };
  }
  if (decision === 'mark_done' || decision === 'dismiss_loop') {
    return { ok: true, action: decision, loop_id: loopId };
  }
  return { ok: false, error: 'Unsupported reflex feedback: ' + decision };
}
