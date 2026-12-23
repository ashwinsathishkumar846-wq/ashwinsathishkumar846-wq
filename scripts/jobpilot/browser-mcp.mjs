// Starts Microsoft's official Playwright MCP server (@playwright/mcp) over stdio.
// On a cloud container it uses the preinstalled Chromium, headless. On your own
// computer it opens a visible Chrome, so you can handle any login or CAPTCHA yourself.
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';

const args = ['-y', '@playwright/mcp@0.0.88', '--isolated'];
const cloudChromium = '/opt/pw-browsers/chromium';
if (existsSync(cloudChromium)) {
  args.push('--headless', '--no-sandbox', '--executable-path', cloudChromium);
  if (process.env.HTTPS_PROXY) args.push('--proxy-server', process.env.HTTPS_PROXY);
}
// npx is npx.cmd on Windows, which needs a shell; every argument here is a constant.
const child = spawn('npx', args, { stdio: 'inherit', shell: process.platform === 'win32' });
child.on('error', (e) => { console.error(`Playwright MCP failed to start: ${e.message}`); process.exit(1); });
child.on('exit', (code) => process.exit(code ?? 1));
for (const s of ['SIGINT', 'SIGTERM']) process.on(s, () => child.kill(s));
