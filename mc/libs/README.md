# libs — 可选编译依赖

这个目录只放**编译期**依赖，不会被打进 `mahjong-*.jar`，也不应该提交到 Git
（根 `.gitignore` 的 `*.jar` 已经忽略）。

## Touhou Little Maid（女仆工作模式）

`src/tlm/java` 里的「打麻将」工作模式要编译，需要 TLM 的 API：

```
libs/touhoulittlemaid-1.5.3.jar
```

把 TLM 1.5.3 的 jar 放在这里再 `gradlew build`，产物就会包含
`mahjong.mc.mob.tlm.*`（`@LittleMaidExtension` + `IMaidTask`）。
**没有这个 jar 时**，`build.gradle` 会跳过 `src/tlm/java`，主 mod 仍然能构建，
只是没有「打麻将」工作模式；村民功能和之前完全一样。

TLM 本身是**可选前置**：不装也能玩麻将；要女仆工作模式时，服务端和客户端都要装
TLM 1.5.3（`mods.toml` 里是 `mandatory=false`）。
