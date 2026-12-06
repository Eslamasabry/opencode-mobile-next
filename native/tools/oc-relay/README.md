# OC Relay

OC Relay runs on Unix and connects an authenticated WebSocket client to an allow-listed ACP agent over stdio.
Start it with `oc-relay --config oc-relay.json`. It listens on `127.0.0.1:4100` by default and allows eight relay
sessions. `--listen ADDRESS` and `--max-sessions N` override those defaults. If you expose it beyond loopback,
use a private transport such as Tailscale to protect the HTTP connection.

```json
{
  "password_hash": "<Argon2id PHC string>",
  "agents": [
    {
      "id": "assistant",
      "name": "Assistant",
      "version": "1.0",
      "executable": "your-acp-agent",
      "args": ["acp"],
      "cwd": "/workspace",
      "allowed_roots": ["/workspace"]
    }
  ]
}
```

Provision an Argon2id PHC string with a fresh salt outside the relay, or start it with `--password-env NAME`
to hash an existing pairing password at launch. In that mode the environment value takes precedence over the
configured hash and the relay removes it from the environment before starting agents.

Relative configured paths are resolved from the configuration directory. A bare executable name is looked up
on the host's `PATH`. The optional client `cwd` resolves relative to the configured agent directory and must
resolve inside one of that agent's `allowed_roots`.

Use `Authorization: Bearer <password>` for `/health`, `/agents`, and `/acp`. Read `protocol` from `/health`
before connecting and refuse a version newer than the client supports. Open `/acp?agent=<id>` and retain the
`X-OC-Relay-Session` response header and last processed `seq`. After a transport drop, reconnect within ten
minutes at `/acp?resume=<token>&after=<seq>`. Pending permission requests can arrive with a sequence the client
has already processed. Close the socket with code `1000` to end the session.

Agent output and replay are held in memory. The relay reports malformed stdout and the presence of stderr to
its local stderr without copying agent output, which can contain private content. Each message can be up to
64 MiB. The replay buffer holds up to 2,000 messages and 8 MiB per session, plus unanswered permission requests.
