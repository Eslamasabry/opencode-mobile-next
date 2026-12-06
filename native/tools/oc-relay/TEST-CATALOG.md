# Relay test catalog

| ID | Behavior | Test |
| --- | --- | --- |
| B-RELAY-000 | The fake agent serves a permission-gated ACP turn over newline-delimited stdio. | `fixture_stdio` |
| B-RELAY-001 | The loopback listener and discovery require a password, stored as a hash. | `relay_wire` |
| B-RELAY-002 | The allow list supplies the child command and confines cwd selection. | `relay_wire` |
| B-RELAY-003 | ACP initialization, session creation, and a turn travel over the socket. | `relay_wire` |
| B-RELAY-004 | Resume replays missed messages in order without spawning or sending the prompt again. | `relay_wire` |
| B-RELAY-005 | An unanswered permission survives buffer eviction and clears after its reply. | `relay_wire` |
| B-RELAY-006 | Ping and pong govern attachments, and the configured session limit is enforced. | `relay_wire` |
| B-RELAY-007 | A normal close or relay shutdown stops and reaps the exact child. | `relay_wire` |
| B-RELAY-008 | The tests-only and implementation revisions yield behavioral red and green. | Door run records |
| B-RELAY-009 | A network client completes a permission-gated turn after a transport drop. | `relay_wire` |
