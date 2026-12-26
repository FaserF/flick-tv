// SPDX-License-Identifier: GPL-3.0-only
// Reference example: Hello Virtual App (schema v2.0)
function onVirtualAppPage(ctx) {
  var name = (ctx && ctx.displayName) ? String(ctx.displayName) : 'Home';
  return {
    title: 'Hello, ' + name,
    blocks: [
      { type: 'hero', heading: 'Hello Virtual App', subtitle: 'Rendered from sandboxed JS SPI v2.0' },
      { type: 'list', items: [{ id: 'tip-1', title: 'Edit plugin.js', subtitle: 'Reload without rebuilding the app' }] }
    ]
  };
}

function onHomeShelves() {
  return [
    {
      id: 'hello-shelf',
      title: 'Hello Highlights',
      items: [{ id: 'welcome', title: 'Welcome to SmartHome Launcher', subtitle: 'Example Plugin' }]
    }
  ];
}
