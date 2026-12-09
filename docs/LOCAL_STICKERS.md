# 本地表情包

聊天输入栏「本地表情包」→「管理」可以多选导入 PNG、JPEG（JPG）、WebP 和 GIF，排列分组与组内顺序，并编辑名称、标签和描述。在选择页点缩略图即发送；管理页可查看较大预览。删除分组把成员移到「未分组」；删除图库项目不删原图，也不删已发消息的独立附件副本。

- 导入用系统文档选择器，只在复制时使用 URI 授权，不持有长期外部访问权限。文件不重编码，动图复用现有 Coil 解码；Android 8.x 使用 GIF 回退解码器，动态 WebP 不保证播放动画。
- 全局和当前助手都开启才提供 `list_stickers` / `send_sticker`，且当前聊天模型须具备工具能力。后台主动消息、酒馆精简工具模式不会注册这两个工具。不会改人格、系统提示或记忆。目录按页返回，图片和绝对路径不进模型；普通聊天工具维持原有授权。两项授权只保存在本机，不能由备份或角色卡导入，也不需要 Android 存储权限。
- 用户手动发送不启动模型。AI 可以发送图片而不另外请求模型总结；工具调用和结果保存在原消息里，普通模型文字和其他工具不被隐藏。表情文件复用图片消息及导出。图片导出是静态截图；Markdown 导出使用现有图片编码；保留原始动画文件请用华灯原生备份。
- 华灯原生备份须包含附件；要同时恢复聊天记录也须包含数据库。RikkaHub 上游兼容备份不带图库。没有新增 Room 表、迁移、应用 ID 或签名变更，不要卸载现有安装来试这项改动。

## 验收

JVM 覆盖图库重开、分组与顺序、失效 ID、导入失败清理、恢复复制路径、默认拒绝/双授权、合法和非法工具参数、成功零工具卡/一张图、普通工具、无自动跟进与模型输入脱敏。另增加 Android 原生 ZIP 暂存恢复回归用例。

仍需在具有相应工具链、使用项目原有构建方案的环境运行 `:app:testDebugUnitTest`、`:app:assembleDebug`，再实测：选择多张图片并手动发送、开关各组合、真实工具调用、重启、删除图库与旧附件独立、聊天删除/分支/重生成、原生备份恢复、GIF/WebP 动画、PNG 及 JPEG。不要使用个人文件或真实凭据做提交素材。

AGPL-3.0。功能设计参考自有 unnamed-home PR #4，针对华灯现有附件、备份和工具接口实现，未复制第三方插件底层或表情素材。

## 存储、引用和授权

| 内容 | 位置与行为 |
| --- | --- |
| 图库索引 | 应用私有 `filesDir/stickers/index.properties`，版本 1，记录稳定 UUID、名称、分组、顺序、标签、说明和 MIME 类型。 |
| 图库图片 | 同一目录的 `<UUID>.<扩展名>`，保留导入字节。不保留系统文档 URI 作为图库依赖。 |
| 聊天副本 | 发送时 `FilesManager` 将图片独立复制到 `filesDir/upload`，持久化为常规 `UIMessagePart.Image`，图片 URL 为该聊天副本的本机文件 URI，附有本地表情标记。历史不查图库 UUID。 |
| 用户授权 | 设备本地 `noBackupFilesDir/sticker-permissions-v1`，不随附件备份或角色卡迁移。新装默认关闭；恢复到已有安装不自动撤销原先授权。 |

发送入口在 `ChatService.buildGenerationTools` 按全局和当前助手开关控制注册，仅支持正常聊天中的工具能力。生成循环每步再读授权；`send_sticker` 执行时在仓库锁内用 UUID 查图库，读取前复查授权，复制后再复查。工具仅接受 UUID，不接受路径、网络 URL 或图片数据。列表工具只向用户已授权的模型提供分页文字元数据；常规请求和历史取回工具排除表情图片和本机路径。成功工具卡隐藏不等于删除历史，真正的图片由正常消息渲染器展示。

原生恢复把备份中白名单里的 `stickers/` 和 `upload/` 文件解包至暂存目录，通过既有恢复流程在重启时应用。图库从恢复的索引按 UUID 与扩展名重新定位图片；聊天仍使用数据库保存的附件 URI，因此恢复历史需同时选择数据库和附件。现有代码没有为聊天图片做跨应用 ID 或 Android 用户目录的绝对 URI 重映射，不能保证这类跨安装的历史图可重新载入。图库清单按归档替换，不是双向合并；请测试可信备份及缺失文件。WebDAV/S3 也共用原生备份格式，主动选中附件时会随备份传输图片。

删除图库项只删图库索引及对应图库副本，不影响外部源文件和已发聊天附件。历史仍遵循现有聊天删除及附件清理规则；删除分组会把成员转到未分组。

## 多消息审计

当前源码仅有未接线的「按段落拆分气泡」翻译；「显示助手气泡」不拆消息。这次未实现多消息。建议将来默认关闭，由模型输出有序的明确文字/表情片段，在一轮内逐段渲染、仍用同一可再生成的消息树节点持久化。不按换行切 Markdown；真正的独立多消息需另行验证流式顺序、撤销和备份语义。

## 分支 CI

`Huadeng stickers debug` 只在个人 Fork 的 `feature/huadeng-local-stickers` 推送时运行，使用 JDK 21、Gradle 9.6.0、仓库声明的 Android/NDK/CMake 版本及 Web 锁文件。先运行 `gradle --no-daemon --stacktrace --console=plain test`，通过后运行 `gradle --no-daemon --stacktrace --console=plain :app:assembleDebug`；不传 `-x`，不使用 release 工作流、不读取 GitHub 签名 Secrets。若产出 APK，先用 `apksigner verify` 验证，再上传；失败保留日志和已有测试报告。

之前执行的 `gradle --no-daemon [--offline] :app:testDebugUnitTest :app:assembleDebug -x :web:buildWebUi` 没进入编译；不使用这个命令验收。以完整的 `gradle --no-daemon --stacktrace --info test assembleDebug` 复现，首个根因是当前环境中的 Java 网络不可达，导致 `build-logic/build.gradle.kts:1` 无法解析 `org.gradle.kotlin.kotlin-dsl:org.gradle.kotlin.kotlin-dsl.gradle.plugin:6.6.4`。`curl` 对 Gradle Plugin Portal 与阿里云 Gradle 插件镜像的对应 POM 返回 200，而 Google Maven 和 Maven Central 返回 404；不是版本不存在。缓存中可见 POM/JAR，但不足以使当前 Gradle 解析成功。这一结果并不能证明任何业务代码已通过编译。

## 表情语义与 AI 可用范围

导入只初始化显示名称和所选分组，不从文件名猜测语义。管理页会将缺描述的表情标为「待补充描述 · 仅可手动发送」；可编辑名称、分组、标签、描述，原有索引和附件格式不变。没有自动识图或新增模型请求。

AI 授权后，`list_stickers` 分页返回有描述且文件有效的表情；每页最多 12 个，字段为 `id`、`name`、`group`、`tags`、`description`，还有下一页才返回 `next_after_id`。用户编写的元数据会随文字请求交给当前模型；不发送图片、Base64、文件名字段或本地路径。显示名称可由原文件名初始化，但从不充当描述。模型应在语义合适时才发送。执行 `send_sticker` 会在读取前重新检查当前授权、描述和文件；删除或清空描述后，旧 ID 即使还留在历史也不能发送。手动发送不受描述限制。
