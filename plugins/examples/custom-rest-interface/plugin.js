// SPDX-License-Identifier: GPL-3.0-only
// Reference example: Custom REST Interface (schema v2.0)
function onConnectorCards() {
  return [
    {
      id: 'rest-health',
      title: 'Example REST Service',
      status: 'online',
      summary: 'Connected via domain-allowlisted http.fetch',
      actions: [{ id: 'ping', label: 'Ping Service' }]
    }
  ];
}

function onAction(actionId, payload) {
  if (String(actionId) === 'ping') {
    return { ok: true, status: 'pong', payload: payload || {} };
  }
  return { ok: false, error: 'Unsupported action: ' + String(actionId) };
}
