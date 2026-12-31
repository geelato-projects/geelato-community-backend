---
title: MCP 运维接入（LLM 运维工具）
sidebar_label: MCP 运维接入
---

# MCP 运维接入（LLM 运维工具）

统一认证中心内置 **MCP（Model Context Protocol）运维端点（`POST /mcp`）**：把用户 / 组织 / 角色 / 权限 / 客户端 / 会话 / 审计等运维能力以 **工具（tool）** 形式暴露给 LLM 客户端（ZCode、Cursor、Qoder、Claude Desktop 等），让 LLM 充当认证中心的运维岗——用自然语言完成查账号、配角色、清会话等日常操作。

> 前置阅读：MCP 复用开放 API 的机器身份与隔离体系，令牌换取与客户端注册详见 [OAuth2 协议接入](oauth2-integration.md#场景二机器对机器client_credentials)；隔离模型与 [管理集成](open-api-management.md) 完全一致。

## 核心特性

- **传输**：Streamable HTTP（无状态 JSON-RPC 2.0，POST 直接返回 JSON，不提供 SSE 推流；GET 返回 405），无需额外桥接进程即可直连。
- **鉴权**：机器身份接入，支持两种写法（产出同一套 appCode / 租户隔离上下文）：
  - `Authorization: Basic base64(clientId:clientSecret)`（**推荐**）：client_secret 不随时间过期，MCP 客户端的静态请求头配置一次长期有效；
  - `Authorization: Bearer <机器令牌>`（兼容 `?access_token=`）：与管理集成同一自省链路，令牌过期需重新获取，适合能自动刷新令牌的脚本 / 网关场景。
- **隔离**：与管理集成同口径——用户 / 组织按调用方绑定租户隔离；角色 / 菜单 / 权限点按 appCode 隔离（读本系统 + `__global__`，写仅本系统）；审计查询强制本租户。**LLM 能操作的数据范围完全由所配置客户端的身份决定**。

## 前置准备

1. 在认证中心注册（或复用）一个 OAuth2 客户端：已启用、授权模式包含 `client_credentials`，并绑定正确的系统编码（appCode）与租户。
2. 组装 Basic 认证头（推荐方式）：

```bash
# Linux / macOS
echo -n "<client_id>:<client_secret>" | base64
# Windows PowerShell
[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("<client_id>:<client_secret>"))
```

输出即为下文的 `<base64(clientId:clientSecret)>`。服务端会校验密钥（与库内密文恒时比对），并复用开放 API 的准入条件（客户端未删除、已启用、含 `client_credentials` 授权模式）。

若选用 Bearer 方式，令牌换取见 [OAuth2 协议接入](oauth2-integration.md#场景二机器对机器client_credentials)（`POST /oauth2/client_token`），响应中的 `access_token` 即令牌值。

## MCP 客户端配置

ZCode（`~/.zcode/cli/config.json` 用户作用域，或设置 → MCP 服务器 → 新建，类型选 HTTP）：

```json
{
  "mcp": {
    "servers": {
      "geelato-auth": {
        "type": "http",
        "url": "https://<认证中心>/mcp",
        "headers": {
          "Authorization": "Basic <base64(clientId:clientSecret)>"
        }
      }
    }
  }
}
```

Cursor / Qoder（`mcp.json`，streamable-http + 请求头）：

```json
{
  "mcpServers": {
    "geelato-auth": {
      "url": "https://<认证中心>/mcp",
      "headers": { "Authorization": "Basic <base64(clientId:clientSecret)>" }
    }
  }
}
```

Claude Desktop（不支持自定义请求头时经 mcp-remote 桥接）：

```json
{
  "mcpServers": {
    "geelato-auth": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "https://<认证中心>/mcp",
               "--header", "Authorization: Basic <base64(clientId:clientSecret)>"]
    }
  }
}
```

:::tip ZCode 连接注意事项
- ZCode 对**没有配置 Authorization 请求头**的远程 MCP 服务会自动走 OAuth 授权探测，对 `/mcp` 会表现为连接失败（401）——务必先按上面的写法配置请求头。
- 配置新建 / 修改后，**新建会话**才会加载；已打开的任务需在输入框发送 `/reload` 重新连接。
- 建在**工作区作用域**的服务器还需在设置页点击「信任」后才会连接。
:::

Basic 方式配置一次即长期有效，无需随令牌过期改配置。若客户端不兼容自定义 Authorization 头，可改用 `Bearer <机器令牌>`（过期后需更新配置并重连）。

:::warning Basic 头等同长效凭证
Basic 头携带的是不过期的 client_secret，必须仅经 HTTPS 或内网传输；客户端配置文件需按密钥保密（纳入版本库时改用环境变量引用）。
:::

## 工具分级

共 **68 个工具**（`auth_*` 61 个为目录 / 权限 / 客户端域，`ops_*` 7 个为运维域），按风险分三档：

### 只读查询（直接执行，共 25 个）

| 工具 | 用途 |
| --- | --- |
| auth_user_page | 分页查询本租户用户目录（keyword 匹配登录名 / 姓名，可按组织与启用状态过滤） |
| auth_user_get | 按 ID 查询本租户用户详情 |
| auth_user_roles | 查询用户在当前系统（appCode）下的角色（直挂角色 + 经组织直挂的角色条目） |
| auth_user_orgs | 查询用户挂靠的组织与直挂的组织角色条目 |
| auth_user_permissions | 查询用户在当前系统下的生效权限聚合（直挂角色 ∪ 组织角色 → 角色权限，再 ∪ 用户直授权限） |
| auth_org_tree | 查询本租户组织树 |
| auth_org_get | 按 ID 查询本租户组织详情 |
| auth_org_users | 分页查询组织下的成员用户（不含下级部门） |
| auth_role_page | 分页查询当前系统（appCode）可见角色 |
| auth_role_get | 按 ID 查询角色详情（本系统 + `__global__` 可见） |
| auth_role_users | 分页查询角色直挂的用户明细 |
| auth_role_permissions | 查询角色已分配的权限点明细（code / name / type / object / rule） |
| auth_menu_tree | 查询当前系统启用菜单树（含 children 层级） |
| auth_permission_page | 分页查询当前系统可见权限点（type：dp / mp / cp / ep / fp 五类） |
| auth_dict_get | 按 ID 查询字典详情（全局数据） |
| auth_dict_items | 按字典编码查询全部字典项（含停用，按 seqNo 升序） |
| auth_client_list | 分页查询本租户 OAuth2 客户端（密钥脱敏） |
| auth_client_get | 按 ID 查询本租户 OAuth2 客户端详情（密钥脱敏，绝不返回明文 / 密文） |
| auth_account_request_get | 按流程幂等键查询账号开通申请单状态（不含密码信息） |
| ops_session_list | 分页查询在线会话（scope=app-users 本系统有授权关系的用户会话；scope=client 经本客户端登录派生的会话） |
| ops_session_by_user | 查询某用户在本系统授权范围内的全部在线终端（多设备） |
| ops_audit_page | 分页查询审计事件（强制限本租户；可按分类 / 动作 / 结果 / 操作者 / 目标 / 客户端 / 时间范围过滤） |
| ops_audit_integrity | 校验审计哈希链完整性（可选时间范围），返回校验报告 |
| ops_health | 认证中心运行态健康概览：令牌存储模式、审计持久化、DB / Redis 探活 |
| auth_diagnose_user_access | 复合诊断：某用户在本系统下是否拥有指定权限点，返回命中类型、来源角色链与缺失原因建议（仅限本租户用户） |

### 普通写（直接执行 + 全量审计，共 29 个）

| 工具 | 用途 |
| --- | --- |
| auth_user_create | 在本租户创建用户（loginName / name 必填；password 缺省由服务端生成） |
| auth_user_update | 更新本租户用户资料（姓名 / 邮箱 / 手机 / 主部门等；登录名与密码不在此修改） |
| auth_user_enable | 启用本租户用户 |
| auth_user_bind_external | 为本租户用户绑定外部身份（provider + externalId，如微信 / 企业微信） |
| auth_org_create | 在本租户创建组织（code / name 必填，pid 缺省为根） |
| auth_org_update | 更新本租户组织（名称 / 上级 / 类型 / 排序 / 备注；编码禁改） |
| auth_org_enable | 启用本租户组织 |
| auth_org_disable | 停用本租户组织 |
| auth_role_create | 在当前系统创建角色（code / name 必填；appCode 由调用方身份绑定） |
| auth_role_update | 更新当前系统角色（名称 / 启用状态 / 排序 / 备注；归属 appCode 禁改） |
| auth_role_enable | 启用当前系统角色 |
| auth_role_disable | 停用当前系统角色（其下用户将失去该角色带来的权限） |
| auth_menu_create | 在当前系统创建菜单（name 必填；父节点可挂全局菜单） |
| auth_menu_update | 更新当前系统菜单（归属 appCode 禁改） |
| auth_permission_create | 在当前系统创建权限点（code / name / type 必填） |
| auth_permission_update | 更新当前系统权限点（归属 appCode 禁改） |
| auth_dict_item_create | 在指定字典下新增字典项（item_appendable=0 的受控字典拒绝新增） |
| auth_dict_item_update | 更新字典项（名称 / 颜色 / 排序 / 备注；item_code 禁改） |
| auth_assign_user_roles | 覆盖式给用户分配当前系统角色（roleIds 为分配后的完整集合，空数组 = 清空；审计记录变更前后快照） |
| auth_assign_user_orgs | 覆盖式给用户挂靠组织（成员身份，不产生角色继承） |
| auth_assign_user_org_roles | 覆盖式给用户直挂组织角色（这是组织角色对用户生效的唯一途径，用户可不属该部门） |
| auth_assign_org_role_users | 覆盖式给某组织角色（orgId × roleId）分配用户 |
| auth_role_add_users | 增量添加用户到当前系统角色（幂等） |
| auth_role_remove_users | 从当前系统角色移除指定用户 |
| auth_role_add_permissions | 增量添加权限点到当前系统角色（幂等；权限点须属本系统或 `__global__`） |
| auth_role_remove_permissions | 从当前系统角色移除指定权限点 |
| auth_role_add_menus | 增量添加菜单到当前系统角色（幂等；菜单须属本系统或 `__global__`） |
| auth_role_remove_menus | 从当前系统角色移除指定菜单 |
| auth_account_provision | 开通账号（幂等）：一次完成建账号 + 服务端生成初始密码 + 分配角色；初始密码仅随成功响应一次性返回 |

### 高危写（两步确认，共 14 个）

| 工具 | 用途 |
| --- | --- |
| auth_user_delete | 逻辑删除本租户用户并强制下线 |
| auth_user_disable | 停用本租户用户并强制下线其全部在线会话 |
| auth_user_reset_password | 重置本租户用户密码并强制下线（password 缺省由服务端生成；新密码不在结果中回显） |
| auth_user_unbind_external | 解绑用户的外部身份，解绑后该外部身份无法再登录此账号 |
| auth_org_delete | 逻辑删除本租户组织（存在未删除子组织时拒绝） |
| auth_role_delete | 删除当前系统角色（其下用户将失去该角色带来的全部权限） |
| auth_menu_delete | 删除当前系统菜单 |
| auth_permission_delete | 删除当前系统权限点 |
| auth_client_disable | 停用本租户 OAuth2 客户端（其令牌签发与集成接入立即不可用） |
| auth_client_reset_secret | 重置本租户 OAuth2 客户端密钥（旧密钥立即失效；新明文仅随本次结果一次性返回，须妥善转交） |
| auth_client_delete | 删除本租户 OAuth2 客户端（其集成接入永久失效） |
| auth_account_regenerate_password | 重新生成开通账号的初始密码（旧密码作废、强制下线；新明文仅随结果一次性返回） |
| ops_session_kickout | 强制下线某用户（可选仅指定设备类型），其须重新登录 |
| ops_session_revoke_token | 按令牌值撤销单个在线令牌（强制下线该 token） |

## 高危两步确认交互

1. LLM 首次调用高危工具（不带 `confirmToken`）：服务端**不执行**，返回 `{status:"CONFIRM_REQUIRED", confirmToken, expiresAt, preview, warning}`，preview 为目标当前状态与影响面。
2. LLM 必须向用户完整复述 preview 与影响，获得明确同意。
3. LLM 携带 `confirmToken` 与**完全相同的业务参数**二次调用，校验通过才执行。
4. 确认令牌一次性、默认 300 秒有效，绑定客户端 + 工具 + 参数指纹；过期、重复使用、参数被篡改、换客户端 / 换工具均拒绝，须重新走第 1 步。
5. 签发与执行两阶段均落审计（meta 含 `channel=mcp`、`tool`、`confirmPhase=ISSUE/EXECUTE`），可在管理端操作记录中追查。

密钥类口径：客户端查询只返回脱敏掩码；`auth_client_reset_secret` 与 `auth_account_regenerate_password` 的新明文仅随确认执行结果一次性返回，须妥善转交，不会再次可查。

## 配套资源

- 机器令牌与客户端注册：[OAuth2 协议接入](oauth2-integration.md)
- 隔离模型与开放 API 端点参考：[管理集成](open-api-management.md)
- 服务与板块总览：[独立服务：统一认证中心](overview.md)
