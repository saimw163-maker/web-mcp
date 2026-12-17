# web-mcp

[![CI](https://github.com/saimw163-maker/web-mcp/actions/workflows/ci.yml/badge.svg)](https://github.com/saimw163-maker/web-mcp/actions/workflows/ci.yml)

A Model Context Protocol (MCP) server written in Kotlin (JVM) that exposes tools
for working with [anekdot.ru](https://anekdot.ru) over
[MCP](https://modelcontextprotocol.io).

> **Status: early development (0.1.0).** The server skeleton, stdio transport and a
> resilient HTTP client layer (retries, backoff, rate limiting) are implemented and
> covered by tests. The only registered tool right now is a demo `ping` tool;
> website-specific tools are not wired up yet.

## Features

- MCP server over **stdio** transport, built on the official
  [Kotlin MCP SDK](https://github.com/modelcontextprotocol/kotlin-sdk)
- Demo tool `ping` to verify the server is reachable
- `WebsiteClient` — a Ktor-based HTTP client layer, ready for website tools:
  - fixed-window rate limiting (default 30 requests/minute)
  - retries with exponential backoff + jitter (timeouts, connection errors, 5xx)
  - browser-like default headers, configurable User-Agent
  - charset-aware HTML responses
- All logs go to **stderr**, keeping the stdout JSON-RPC stream clean

## Requirements

- JDK 25 — Gradle toolchains auto-provision it via the
  [Foojay resolver](https://foojay.io) if you don't have it installed

## Build & run

```bash
./gradlew build        # compile + run tests
./gradlew test         # tests only
./gradlew run          # start the MCP server in the foreground (JSON-RPC over stdio)
./gradlew installDist  # create a runnable distribution under build/install/web-mcp
```

## Connect an MCP client

The server speaks JSON-RPC over stdio. Example client configuration:

```json
{
  "mcpServers": {
    "web-mcp": {
      "command": "/absolute/path/to/web-mcp/build/install/web-mcp/bin/web-mcp"
    }
  }
}
```

Run `./gradlew installDist` first — it creates the start scripts with the full
classpath under `build/install/web-mcp/bin/`.

## Architecture

```
src/main/kotlin/ai/anekdot/
├── Main.kt               # MCP server bootstrap, tool registration, stdio transport
└── http/WebsiteClient.kt # HTTP client: retry/backoff, rate limiting
```

1. `main()` creates the MCP `Server` via `createServer()`, registers tools and binds
   them to a `StdioServerTransport`.
2. An MCP client spawns the process and exchanges JSON-RPC messages over
   stdin/stdout.
3. Website tools (planned) will use `WebsiteClient` for rate-limited, retrying
   access to the target site.

## Tests

22 tests (JUnit 5, Ktor MockEngine, MCP SDK test transport) covering the MCP
client/server round trip, retry logic, rate limiting, headers and redirects:

```bash
./gradlew test
```

## License

MIT — see [LICENSE](LICENSE).
