// SPDX-License-Identifier: GPL-3.0-only
// Built-in autonomous_assistant plugin: Smart Reply Drafter (schema v2.0)

var FILLER_TOKEN = '(?:ok|okay|k|kk|yes|no|yep|nope|yeah|nah|thanks|thx|ty|lol|haha|cool|nice|sure|got it|sounds good|danke|ja|nein|klar|alles klar|super|passt|top|bis dann|bye|👍|👌|❤️|😂|🙏)';
var FILLER_RE = new RegExp('^' + FILLER_TOKEN + '(?:[\\s,!.]+' + FILLER_TOKEN + ')*[.!?,\\s]*$', 'i');
var SCHEDULE_RE = /\b(when|tomorrow|today|tonight|time|meet|meeting|dinner|lunch|coffee|call|morgen|heute|treffen|termin|wann|zeit)\b/i;
var QUESTION_RE = /\?|\b(can you|could you|would you|did you|have you|what do you|kannst du|könntest du|hast du|wie sieht)\b/i;
var REQUEST_RE = /\b(please|send|share|check|review|confirm|bitte|schick|prüf|bestätig)\b/i;

function _opts(ctx) {
  return (ctx && ctx.options) ? ctx.options : {};
}

function _words(text) {
  var cleaned = text.replace(/\s+/g, ' ').trim();
  if (!cleaned) return [];
  return cleaned.split(' ');
}

function _isGerman(text) {
  return /\b(der|die|das|und|ich|du|wir|nicht|kannst|bitte|morgen|heute|danke|termin|wann)\b/i.test(text);
}

function _buildDrafts(body, tone, maxDrafts) {
  var de = _isGerman(body);
  var formal = tone === 'formal';
  var drafts = [];

  if (SCHEDULE_RE.test(body)) {
    drafts.push({
      id: 'draft-schedule-1',
      tone: formal ? 'formal' : 'concise',
      text: de
        ? (formal ? 'Vielen Dank, ich prüfe meinen Kalender und gebe Ihnen zeitnah Bescheid.' : 'Ich schaue kurz in meinen Kalender und melde mich gleich mit einer Uhrzeit.')
        : (formal ? 'Thank you, I will check my calendar and get back to you shortly.' : 'Let me check my calendar and I will get back to you with a time.')
    });
    drafts.push({
      id: 'draft-schedule-2',
      tone: 'alternative',
      text: de
        ? 'Passt bei mir grundsätzlich — wann wäre es dir am liebsten?'
        : 'That works on my end in general — what time works best for you?'
    });
  } else if (REQUEST_RE.test(body)) {
    drafts.push({
      id: 'draft-request-1',
      tone: formal ? 'formal' : 'concise',
      text: de
        ? (formal ? 'Ich kümmere mich darum und melde mich, sobald es erledigt ist.' : 'Alles klar, ich schaue mir das an und melde mich, sobald ich es habe.')
        : (formal ? 'I will take care of this and follow up once completed.' : 'On it — I will check this and follow up as soon as it is ready.')
    });
    drafts.push({
      id: 'draft-request-2',
      tone: 'clarify',
      text: de
        ? 'Ich erledige das später heute. Gibt es noch eine Frist, die ich beachten soll?'
        : 'I can handle this later today. Is there a specific deadline I should keep in mind?'
    });
  } else if (QUESTION_RE.test(body)) {
    drafts.push({
      id: 'draft-question-1',
      tone: formal ? 'formal' : 'concise',
      text: de
        ? (formal ? 'Ich prüfe das gerne und antworte Ihnen in Kürze.' : 'Gute Frage — ich schaue kurz nach und gebe dir gleich Bescheid.')
        : (formal ? 'I will look into this and reply with details shortly.' : 'Good question — let me check and reply with details shortly.')
    });
    drafts.push({
      id: 'draft-question-2',
      tone: 'later',
      text: de
        ? 'Habe deine Nachricht gesehen, antworte dir ausführlicher sobald ich Zeit habe.'
        : 'Saw your message — I will reply properly as soon as I have a moment.'
    });
  } else {
    drafts.push({
      id: 'draft-context-1',
      tone: formal ? 'formal' : 'concise',
      text: de
        ? 'Danke für das Update — ich melde mich später noch dazu.'
        : 'Thanks for the update — I will follow up on this later.'
    });
  }

  return drafts.slice(0, maxDrafts);
}

function _evaluate(ctx, forceTone) {
  var opts = _opts(ctx);
  if (opts.enabled === false) {
    return { action: 'pass', handled: false, auto_send: false, reason: 'disabled' };
  }
  var category = (ctx && ctx.category) ? String(ctx.category).toLowerCase() : '';
  var isMessaging = (ctx && ctx.is_messaging === true) || category === 'msg' || category === 'message' || category === 'email';
  if (!isMessaging) {
    return { action: 'pass', handled: false, auto_send: false, reason: 'not_messaging' };
  }

  var prefs = (ctx && ctx.learned_preferences) ? ctx.learned_preferences : {};
  var sender = (ctx && ctx.sender) ? String(ctx.sender) : '';
  if (sender && prefs.suppressed_senders && prefs.suppressed_senders[sender]) {
    return { action: 'pass', handled: false, auto_send: false, reason: 'sender_suppressed' };
  }

  var body = (ctx && ctx.body) ? String(ctx.body).trim() : '';
  if (!body) {
    return { action: 'pass', handled: false, auto_send: false, reason: 'empty_text' };
  }
  if (opts.skip_filler_messages !== false && FILLER_RE.test(body)) {
    return { action: 'pass', handled: false, auto_send: false, reason: 'filler_only' };
  }

  var configuredMin = (typeof opts.min_word_count === 'number') ? opts.min_word_count : 4;
  var minWords = configuredMin > 3 ? configuredMin : 4;
  var wordCount = _words(body).length;
  if (wordCount <= 3 || wordCount < minWords) {
    return { action: 'pass', handled: false, auto_send: false, reason: 'too_short', word_count: wordCount };
  }

  var maxDrafts = (typeof opts.max_drafts === 'number' && opts.max_drafts >= 1) ? Math.min(opts.max_drafts, 4) : 2;
  var tone = forceTone || (prefs.preferred_tone ? String(prefs.preferred_tone) : 'concise');
  var drafts = _buildDrafts(body, tone, maxDrafts);

  return {
    action: 'draft_replies',
    handled: true,
    auto_send: false,
    requires_user_confirm: true,
    word_count: wordCount,
    sender: sender || null,
    drafts: drafts,
    confidence: 0.86
  };
}

function onNotificationTriage(ctx) {
  return _evaluate(ctx, null);
}

function onAssistantJob(job, ctx) {
  var kind = (job && job.kind) ? String(job.kind) : '';
  if (kind === 'send_reply' || kind === 'auto_send') {
    return { ok: false, auto_send: false, error: 'auto_send_forbidden' };
  }
  if (kind === 'regenerate_drafts') {
    var tone = (job && job.tone) ? String(job.tone) : 'concise';
    var res = _evaluate(job.notification || ctx, tone);
    res.ok = true;
    res.job = kind;
    res.auto_send = false;
    return res;
  }
  if (kind === 'discard_draft') {
    return {
      ok: true,
      job: kind,
      auto_send: false,
      discarded_draft_id: (job && job.draft_id) ? String(job.draft_id) : null
    };
  }
  return { ok: false, auto_send: false, error: 'Unsupported assistant job: ' + kind };
}

function onReflexFeedback(feedback, ctx) {
  var decision = (feedback && feedback.decision) ? String(feedback.decision) : '';
  var sender = (feedback && feedback.sender) ? String(feedback.sender) : '';
  if (decision === 'suppress_sender' || decision === 'reject_source') {
    return { ok: true, action: 'persist_sender_suppression', sender: sender, auto_send: false };
  }
  if (decision === 'allow_sender' || decision === 'allow_next_time') {
    return { ok: true, action: 'clear_sender_suppression', sender: sender, auto_send: false };
  }
  if (decision === 'preferred_tone' || decision === 'edited_draft') {
    var opts = _opts(ctx);
    return {
      ok: true,
      action: 'update_tone_preference',
      sender: sender || null,
      preferred_tone: (feedback && feedback.tone) ? String(feedback.tone) : 'concise',
      enabled: opts.enabled !== false,
      auto_send: false
    };
  }
  return { ok: false, auto_send: false, error: 'Unsupported reflex feedback: ' + decision };
}
