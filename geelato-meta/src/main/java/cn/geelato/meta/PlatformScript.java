package cn.geelato.meta;

import cn.geelato.core.meta.model.entity.BaseEntity;
import cn.geelato.lang.meta.Col;
import cn.geelato.lang.meta.Entity;
import cn.geelato.lang.meta.Title;
import lombok.Getter;
import lombok.Setter;

/**
 * 平台脚本（接口/调度/事件共用的脚本一等实体）。
 */
@Getter
@Setter
@Entity(name = "platform_script", catalog = "platform")
@Title(title = "平台脚本")
public class PlatformScript extends BaseEntity {

    @Title(title = "脚本编码", description = "租户内唯一，消费方以编码引用。")
    @Col(name = "code", nullable = false)
    private String code;

    @Title(title = "显示名")
    private String name;

    @Title(title = "分组名称")
    @Col(name = "group_name")
    private String groupName;

    @Title(title = "语言", description = "js / python，wasm 预留。")
    private String language = "js";

    @Title(title = "所属应用")
    @Col(name = "app_id")
    private String appId;

    @Title(title = "编排源", description = "命令块树 DSL JSON，手写脚本为空。")
    @Col(name = "source_content")
    private String sourceContent;

    @Title(title = "脚本内容", description = "无参函数表达式 JS，编排编译或手写。")
    @Col(name = "content", nullable = false)
    private String content;

    @Title(title = "内容哈希", description = "content 的 sha256，变更检测与缓存指纹。")
    @Col(name = "content_hash")
    private String contentHash;

    @Title(title = "发布快照", description = "production 态执行体，编辑工作副本不影响线上。")
    @Col(name = "published_content")
    private String publishedContent;

    @Title(title = "发布快照哈希")
    @Col(name = "published_content_hash")
    private String publishedContentHash;

    @Title(title = "乐观锁版本")
    private Integer version = 1;

    @Title(title = "发布版本号", description = "每次发布递增。")
    private Integer revision = 0;

    @Title(title = "生命周期状态", description = "draft/design/development/testing/production/deprecated/retired。")
    private String status = "draft";

    @Title(title = "是否启用。0：禁用；1：启用。执行期校验。")
    @Col(name = "enable_status")
    private int enableStatus = 1;

    @Title(title = "执行超时毫秒", description = "空用全局缺省。")
    @Col(name = "timeout_ms")
    private Integer timeoutMs;

    @Title(title = "试运行缺省参数 JSON")
    @Col(name = "default_params")
    private String defaultParams;

    @Title(title = "描述")
    private String description;
}
