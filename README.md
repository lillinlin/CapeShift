# Cape Rotator（Fabric 模组，26.3 – 26.4.1）

定时在玩家戴过的披风之间随机切换。服务端单装即可运行；客户端也装时，佩戴者自己能无加载画面地看到变化。

## 谁能看到什么
| 佩戴者 | 其他玩家 | 佩戴者自己 |
|---|---|---|
| 客户端装了模组（含单人 / 局域网房主） | 立即看到 | 立即看到，无加载画面 |
| 原版客户端 | 立即看到 | 默认看不到 |
| 原版客户端 + `vanillaSelfRefresh: true` | 立即看到 | 能看到，每次切换有加载画面 |

## 安装
`mods/` 里放本 jar 和对应版本的 Fabric API。服务器需 `online-mode=true`。

## 收集披风
- **装了客户端模组**：进服后输入 `/capecollect`。模组逐款换上你账号里的披风并上传签名外观，完成后换回原来那款。每款约 1 分钟。登录令牌只发给 Mojang，不会发给服务器。
- **原版客户端**：戴一款披风进服即被记录；换另一款后重启游戏再进服，重复直到收集完。

换皮肤后需重新收集。

## 切换效果
附魔符文向背后汇聚（所有人可见）；装了客户端模组的人还能看到披风上的附魔光效。鞘翅暂无光效。

命令：`/cape list`、`/cape next`、`/cape toggle`、`/cape reload`（管理员）。

配置 `config/caperotator/config.json`：`intervalMinutes`（默认 5，最小 0.5）、`particles`、`sound`、`glint`、`vanillaSelfRefresh`（默认 false）。

## 编译
推送到 GitHub 后由 Actions 产出26.3、26.4、26.4.1 三个版本的 jar。本地编译需要 Java 25：`gradle build`（默认 26.4.1）。
