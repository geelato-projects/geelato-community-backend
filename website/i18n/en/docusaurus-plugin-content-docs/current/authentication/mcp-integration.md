---
id: mcp-integration
title: MCP Ops Integration (LLM Ops Tools)
sidebar_label: MCP Ops Integration
---

# MCP Ops Integration (LLM Ops Tools)

The Unified Authentication Center embeds an **MCP (Model Context Protocol) ops endpoint (`POST /mcp`)**: it exposes user / org / role / permission / client / session / audit operations capabilities as **tools** to LLM clients (ZCode, Cursor, Qoder, Claude Desktop, etc.), letting an LLM act as the auth center's ops engineer — querying accounts, assigning roles or clearing sessions in natural language.

> Prerequisite: MCP reuses the machine identity and isolation system of the open API — see [OAuth2 Protocol Integration](oauth2-integration.md#mode-2-machine-to-machine-client_credentials) for client registration and token handling; the isolation model is identical to [Management Integration](open-api-management.md).

## Key Features

- **Transport**: Streamable HTTP (stateless JSON-RPC 2.0 — POST returns JSON directly, no SSE streaming; GET returns 405), connectable directly without a bridge process.
- **Authentication**: machine identity, two header styles (both produce the same appCode / tenant isolation context):
  - `Authorization: Basic base64(clientId:clientSecret)` (**recommended**): client_secret never expires, so the static header configuration of MCP clients stays valid long-term;
  - `Authorization: Bearer <machine token>` (also accepts `?access_token=`): same introspection chain as Management Integration; the token expires and must be re-fetched — suited to scripts / gateways that refresh tokens automatically.
- **Isolation**: same rules as Management Integration — users / orgs are tenant-scoped per the caller's binding; roles / menus / permission points are scoped by appCode (read: own system + `__global__`, write: own system only); audit queries are forced to the caller's tenant. **The data an LLM can touch is entirely determined by the configured client identity.**

## Before You Start

1. Register (or reuse) an OAuth2 client in the auth center: enabled, grant types include `client_credentials`, bound to the correct system code (appCode) and tenant.
2. Build the Basic header (recommended):

```bash
# Linux / macOS
echo -n "<client_id>:<client_secret>" | base64
# Windows PowerShell
[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("<client_id>:<client_secret>"))
```

The output is the `<base64(clientId:clientSecret)>` used below. The server verifies the secret (constant-time comparison against the stored ciphertext) and reuses the open API admission rules (client not deleted, enabled, `client_credentials` grant included).

For the Bearer style, fetch the token per [OAuth2 Protocol Integration](oauth2-integration.md#mode-2-machine-to-machine-client_credentials) (`POST /oauth2/client_token`); the `access_token` field in the response is the token value.

## MCP Client Configuration

ZCode (user-scope `~/.zcode/cli/config.json`, or Settings → MCP Servers → Add, type HTTP):

```json
{
  "mcp": {
    "servers": {
      "geelato-auth": {
        "type": "http",
        "url": "https://<auth-host>/mcp",
        "headers": {
          "Authorization": "Basic <base64(clientId:clientSecret)>"
        }
      }
    }
  }
}
```

Cursor / Qoder (`mcp.json`, streamable-http + headers):

```json
{
  "mcpServers": {
    "geelato-auth": {
      "url": "https://<auth-host>/mcp",
      "headers": { "Authorization": "Basic <base64(clientId:clientSecret)>" }
    }
  }
}
```

Claude Desktop (bridge via mcp-remote when custom headers are unsupported):

```json
{
  "mcpServers": {
    "geelato-auth": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "https://<auth-host>/mcp",
               "--header", "Authorization: Basic <base64(clientId:clientSecret)>"]
    }
  }
}
```

:::tip Notes on ZCode connectivity
- For a remote MCP server **without an Authorization header**, ZCode automatically runs an OAuth discovery flow, which surfaces as a connection failure (401) against `/mcp` — always configure the header as shown above.
- After creating / changing the configuration, **a new session** loads it; for already-open tasks send `/reload` in the input box to reconnect.
- Servers created in the **workspace scope** also need to be trusted on the settings page before connecting.
:::

The Basic style is configured once and stays valid — no config edits when tokens expire. If a client cannot send a custom Authorization header, fall back to `Bearer <machine token>` (update the config and reconnect on expiry).

:::warning The Basic header is a long-lived credential
The Basic header carries the non-expiring client_secret: transmit it only over HTTPS or inside a private network; protect client config files like secrets (reference environment variables instead when committing to version control).
:::

## Tool Tiers

**68 tools** in total (`auth_*`: 61 for directory / permission / client domains; `ops_*`: 7 for ops), split into three risk tiers:

### Read-only (executed directly, 25 tools)

| Tool | Purpose |
| --- | --- |
| auth_user_page | Page through the tenant's user directory (keyword matches login name / display name; filter by org and enabled status) |
| auth_user_get | Get a tenant user's details by ID |
| auth_user_roles | List a user's roles in the current system (appCode): directly assigned roles plus org-direct role entries |
| auth_user_orgs | List the orgs a user belongs to and their org-direct role entries |
| auth_user_permissions | Aggregate a user's effective permissions in the current system (direct roles ∪ org roles → role permissions, plus user-direct permissions) |
| auth_org_tree | Get the tenant's org tree |
| auth_org_get | Get a tenant org's details by ID |
| auth_org_users | Page through an org's member users (membership only; excludes sub-departments) |
| auth_role_page | Page through roles visible to the current system (appCode) |
| auth_role_get | Get a role's details by ID (own system + `__global__` visible) |
| auth_role_users | Page through the users directly attached to a role |
| auth_role_permissions | List a role's assigned permission points (code / name / type / object / rule) |
| auth_menu_tree | Get the current system's enabled menu tree (with children hierarchy) |
| auth_permission_page | Page through permission points visible to the current system (types: dp / mp / cp / ep / fp) |
| auth_dict_get | Get a dictionary's details by ID (global data) |
| auth_dict_items | List all items of a dictionary by code (incl. disabled, ordered by seqNo) |
| auth_client_list | Page through the tenant's OAuth2 clients (secrets masked) |
| auth_client_get | Get an OAuth2 client's details by ID (secrets masked; plaintext / ciphertext never returned) |
| auth_account_request_get | Query an account-provisioning request's status by its idempotency key (no password info) |
| ops_session_list | Page through online sessions (scope=app-users: sessions of users with authorization in this system; scope=client: sessions derived from this client's login) |
| ops_session_by_user | List all online devices of a user within this system's authorization scope |
| ops_audit_page | Page through audit events (forced to the caller's tenant; filter by category / action / result / operator / target / client / time range) |
| ops_audit_integrity | Verify the audit hash chain within an optional time range and return a report |
| ops_health | Auth center runtime health overview: token storage mode, audit persistence, DB / Redis probes |
| auth_diagnose_user_access | Composite diagnosis: whether a user holds a permission point in this system — hit type, source role chain and suggestions for what is missing (tenant users only) |

### Regular writes (executed directly + full auditing, 29 tools)

| Tool | Purpose |
| --- | --- |
| auth_user_create | Create a user in the tenant (loginName / name required; password generated server-side when omitted) |
| auth_user_update | Update a tenant user's profile (name / email / phone / primary dept; login name and password are not changed here) |
| auth_user_enable | Enable a tenant user |
| auth_user_bind_external | Bind an external identity to a tenant user (provider + externalId, e.g. WeChat / WeCom) |
| auth_org_create | Create an org in the tenant (code / name required; pid defaults to root) |
| auth_org_update | Update a tenant org (name / parent / type / order / remark; code immutable) |
| auth_org_enable | Enable a tenant org |
| auth_org_disable | Disable a tenant org |
| auth_role_create | Create a role in the current system (code / name required; appCode bound to the caller's identity) |
| auth_role_update | Update a role of the current system (name / enabled status / order / remark; owning appCode immutable) |
| auth_role_enable | Enable a role of the current system |
| auth_role_disable | Disable a role (its users lose the permissions it grants) |
| auth_menu_create | Create a menu in the current system (name required; parent may be a global menu) |
| auth_menu_update | Update a menu of the current system (owning appCode immutable) |
| auth_permission_create | Create a permission point in the current system (code / name / type required) |
| auth_permission_update | Update a permission point of the current system (owning appCode immutable) |
| auth_dict_item_create | Add a dictionary item (rejected for dictionaries with item_appendable=0) |
| auth_dict_item_update | Update a dictionary item (name / color / order / remark; item_code immutable) |
| auth_assign_user_roles | Replace-set assignment of current-system roles to a user (roleIds is the complete post-assignment set; empty array clears; audit snapshots before/after) |
| auth_assign_user_orgs | Replace-set org membership for a user (membership only; no role inheritance) |
| auth_assign_user_org_roles | Replace-set org-direct role bindings for a user (the only way an org role takes effect for a user; the user need not belong to the dept) |
| auth_assign_org_role_users | Replace-set user assignment for an org role (orgId × roleId) |
| auth_role_add_users | Incrementally add users to a current-system role (idempotent) |
| auth_role_remove_users | Remove specific users from a current-system role |
| auth_role_add_permissions | Incrementally add permission points to a current-system role (idempotent; points must belong to this system or `__global__`) |
| auth_role_remove_permissions | Remove specific permission points from a current-system role |
| auth_role_add_menus | Incrementally add menus to a current-system role (idempotent; menus must belong to this system or `__global__`) |
| auth_role_remove_menus | Remove specific menus from a current-system role |
| auth_account_provision | Provision an account (idempotent): create user + server-generated initial password + role assignment in one call; the initial password is returned once in the success response only |

### High-risk writes (two-step confirmation, 14 tools)

| Tool | Purpose |
| --- | --- |
| auth_user_delete | Logically delete a tenant user and force logout |
| auth_user_disable | Disable a tenant user and force-logout all their online sessions |
| auth_user_reset_password | Reset a tenant user's password and force logout (password generated server-side when omitted; the new password is never echoed in the result) |
| auth_user_unbind_external | Unbind a user's external identity — that external identity can no longer log into this account |
| auth_org_delete | Logically delete a tenant org (rejected if undeleted child orgs exist) |
| auth_role_delete | Delete a current-system role (its users lose all permissions it grants) |
| auth_menu_delete | Delete a menu of the current system |
| auth_permission_delete | Delete a permission point of the current system |
| auth_client_disable | Disable a tenant OAuth2 client (its token issuance and integrations stop working immediately) |
| auth_client_reset_secret | Reset a tenant OAuth2 client's secret (old secret invalidated immediately; the new plaintext is returned once with this result — pass it along carefully) |
| auth_client_delete | Delete a tenant OAuth2 client (its integrations are permanently disabled) |
| auth_account_regenerate_password | Regenerate a provisioned account's initial password (old password invalidated + force logout; the new plaintext is returned once with the result) |
| ops_session_kickout | Force a user offline (optionally only for a given device type); they must log in again |
| ops_session_revoke_token | Revoke a single online token by its value (force logout of that token) |

## Two-Step Confirmation for High-Risk Tools

1. First call to a high-risk tool (without `confirmToken`): the server does **not** execute and returns `{status:"CONFIRM_REQUIRED", confirmToken, expiresAt, preview, warning}`; `preview` describes the target's current state and the blast radius.
2. The LLM must relay the preview and impact to the user and obtain explicit consent.
3. The LLM calls again with the `confirmToken` and **exactly the same business arguments**; execution happens only after validation passes.
4. The confirmation token is single-use, valid for 300s by default, bound to client + tool + argument fingerprint; expiry, reuse, tampered arguments, or a different client / tool are all rejected — restart from step 1.
5. Both issuance and execution are audited (meta contains `channel=mcp`, `tool`, `confirmPhase=ISSUE/EXECUTE`), traceable in the admin console's audit records.

Secret handling: client queries only return masked values; the new plaintext from `auth_client_reset_secret` and `auth_account_regenerate_password` is returned once with the confirmed execution result — pass it along carefully, it cannot be queried again.

## Related Resources

- Machine tokens and client registration: [OAuth2 Protocol Integration](oauth2-integration.md)
- Isolation model and open API endpoint reference: [Management Integration](open-api-management.md)
- Service and blocks overview: [Independent Service — Unified Authentication Center](overview.md)
