# Paseo protocol 1 wire contract (B-MIG-007)

One shared fixture of the Paseo protocol-1 frames the app exchanges with its agents' helper. The app's client
(`PaseoContractFixtureTest` in `:protocol:paseo`), the Python stub (`e2e/fixtures/tests/test_fx_paseo.py`) and, later,
the Rust host (`native/tools/oc-relay` phone tests) all run against these files, so swapping the helper cannot change
the wire unnoticed.

## Format

One JSON file per exchange:

- `exchange`: the exchange's name; `protocol`: always 1; `proves`: what the exchange pins (lines of one text).
- `frames`: in wire order, each `{"from": "client" | "server", "frame": <one text frame>}`.
- `close` (optional): the WebSocket close code the daemon ends with after the last frame.
- `support` (optional, true): an exchange another one needs first (not one of the B-MIG-007 list).

Placeholders: `{{requestId}}` is the per-socket correlation id the client picks for a request (the app uses
`m<epoch>_<n>`); a server frame repeats the request's own value there. `clientId` is `cid_fixture` (the app makes a
random `cid_` + 32 hex). Every id, folder (`/work/project`), host name and version here is made up: no secret,
address or real id.

Compare frames after JSON normalisation: parse, then compare as JSON values (object key order and whitespace do not
count). A missing key and a `null` value are different.

## Exchanges

|File|Exchange|
|---|---|
|`hello.json`|hello → `server_info`|
|`hello-rejected-4401.json`|hello → `hello.rejected` `password_required`, close 4401|
|`hello-rejected-4003.json`|hello → `hello.rejected` `incompatible_protocol`, close 4003|
|`server-info-features.json`|`server_info` `features.workspaceFileEditing` negotiation|
|`fetch-agents.json`|`fetch_agents_request` with `persistence {provider, sessionId}`|
|`create-agent.json`|`create_agent_request` with `clientMessageId` (dedup)|
|`send-agent-message.json`|`send_agent_message_request` with `messageId` (dedup)|
|`fetch-agent-timeline.json`|`fetch_agent_timeline_request`, `epoch`, `startCursor`/`endCursor`; no wake|
|`permission-native.json`|native Claude permission (no `metadata.options`) → plain `behavior`|
|`permission-acp.json`|ACP permission → only `allow_once`/`reject_once` choices, `selectedActionId`|
|`ping-pong.json`|`ping` → `pong`|
|`fetch-agent.json`|support: `fetch_agent_request`|
|`providers-snapshot.json`|support: `get_providers_snapshot_request`|

## Sources (as of this fixture)

App client, under `native/protocol/paseo/src/commonMain/kotlin/io/github/eslamasabry/oc/protocol/paseo/`:

- `transport/PaseoTransport.kt:197` `helloFrame` (hello); `:183` keep-alive ping; `:315` the `session` envelope and
  `requestId`; `:414` pong ignored; `:416` `hello.rejected`; `:435` `server_info` (version, features);
  `:641`/`:644` close codes 4401/4003; `:682` `rejectionFailure`.
- `gateway/PaseoGateway.kt:754` `readSessionPage` (`fetch_agents_request`); `:997` `mayWake` (no wake) and `:1031`
  `readMessages` (`fetch_agent_timeline_request`); `:1397` `send_agent_message_request`; `:1533`
  `create_agent_request`; `:1961` `get_providers_snapshot_request`; `:2442` `fetchAgent`; `:2517` permission push.
- `requests/PaseoRequestBook.kt:585` native answer; `:626` `replyHostPermission` (ACP `selectedActionId`).
- `requests/PaseoHostAgents.kt:199` `paseoHostAgentContinuation` (persistence); `:220` `paseoHostPermission`.
- `mappers/PaseoMappers.kt:526` `paseoTimeline`.

Daemon side: `native/e2e/fixtures/servers/fx_paseo.py:807` `on_message` (ping → pong), `:840` hello and rejections,
`:875` agents, `:883` one agent, `:891` timeline (epoch and cursors), `:912` providers, `:939` create, `:970` send.
Frame shapes also follow `gateway/Paseo0153Frames.kt` (captured from Paseo 0.15.3) in the app's tests.
