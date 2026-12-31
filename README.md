# Cape Rotator（Fabric 服务端模组）

状态：0.1.0，**尚未编译、尚未进游戏测试**。

## 编译
需要 Java 25。
- GitHub：把本目录推到仓库，Actions 的 build 任务会产出 26.3 和 26.4.1 两个 jar。
- 本机或 VPS（需安装较新的 Gradle）：
  - 26.4 / 26.4.1：`gradle build`
  - 26.3：`gradle build -Pminecraft_version=26.3 -Pminecraft_range=26.3.x -Pfabric_api_version=0.165.0+26.3`
- 产物在 `build/libs/`。

## 安装
服务端放入 `mods/`：本 jar 和对应版本的 Fabric API。`online-mode=true`。玩家无需安装任何东西。

## 使用
1. 玩家戴一款披风进服，即被记录。
2. 在启动器或官网换另一款，重新进服。重复直到收集完。
3. 之后自动随机轮换。换皮肤后需重新收集。

命令：`/cape list`、`/cape next`、`/cape toggle`、`/cape reload`（管理员）。

配置 `config/caperotator/config.json`：`intervalMinutes`（默认 5，最小 0.5）、`particles`、`sound`。

## 测试清单
- [ ] 两个版本编译通过
- [ ] 本人按 F5、其他玩家都能看到新披风和鞘翅
- [ ] 切换后区块、背包、经验、药水效果、权限正常
- [ ] 切换时自己屏幕的闪烁是否可接受
- [ ] 切换后聊天和 Tab 列表正常
- [ ] 骑乘、滑翔、打开箱子时不切换
