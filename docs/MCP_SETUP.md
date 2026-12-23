# MCP integrations

| Integration | Provided by | Status when built (23 Dec 2026) |
|---|---|---|
| Browser | `.mcp.json`, official `@playwright/mcp` 0.0.88 | Started, listed its tools and opened a public page |
| Gmail | claude.ai connector (Google's hosted server) | Connected, read test passed, **but the account was not the profile owner's** |
| Google Calendar | claude.ai connector (Google's hosted server) | Same as Gmail |

## Google account must be yours

JobPilot compares the connected address with `contact.google_account` in your profile, and refuses to use Gmail or
Calendar if they differ. To switch accounts:

1. Open <https://claude.ai/customize/connectors>.
2. Disconnect Gmail and Google Calendar.
3. Connect each again, choosing the Google account you apply from.
4. Start a new Claude Code session and run `/jobpilot-start`.

If you did not connect the current account yourself, find out who uses your Claude login. Its owner can also
remove the access at <https://myaccount.google.com/connections>.

## Alternative: your own Google OAuth client

Use this only if the connectors are not available to you. It is not tested here. Google's guide is
[Configure the Google Workspace MCP servers](https://developers.google.com/workspace/guides/configure-mcp-servers);
follow it for scopes and the consent screen.

1. In a Google Cloud project, enable the APIs:

   ```bash
   gcloud services enable gmail.googleapis.com calendar-json.googleapis.com gmailmcp.googleapis.com calendarmcp.googleapis.com --project=PROJECT_ID
   ```

2. Create an OAuth client with the redirect address `http://localhost:8080/callback`.
3. Add the servers. Claude Code asks for the secret and keeps it outside the repository:

   ```bash
   claude mcp add --transport http --client-id YOUR_CLIENT_ID --client-secret --callback-port 8080 gmail https://gmailmcp.googleapis.com/mcp/v1
   ```

   ```bash
   claude mcp add --transport http --client-id YOUR_CLIENT_ID --client-secret --callback-port 8080 google-calendar https://calendarmcp.googleapis.com/mcp/v1
   ```

4. Run `/mcp` in Claude Code and sign in to each.

These servers are deliberately not in `.mcp.json`: project servers take precedence over connectors, so entries
without a client ID could hide a working connection.

## Approval prompts

`.claude/settings.json` makes Claude Code ask before every Gmail send, reply or forward, every calendar
change, and browser form filling or file upload. It covers the server names `Gmail`, `claude_ai_Gmail`, `gmail`
and their Calendar equivalents. If yours has another name, add it there.
