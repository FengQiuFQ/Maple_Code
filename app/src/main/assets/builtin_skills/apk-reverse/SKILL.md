---
name: apk-reverse
description: 分析与编辑 Android APK、DEX、Smali、资源、签名和 ELF；使用内置 Linux 工具完成解包、反编译、修改、回编译、对齐与验签。
---

# APK 分析与编辑

在 Maple_Code 的 Linux 终端执行。先在“Linux 环境与依赖 → APK 分析”安装工具；需要完整的资源回编译、APK 签名与对齐时使用 Debian。Alpine 提供 Java 分析工具、APKEditor、Smali、Capstone 与文件编辑器。所有路径使用终端内的工作区路径，调用 `terminal_exec` 时选择已安装工具的 Linux 环境，不使用 Android shell。

## 先确认输入和工具

- 保留输入 APK，派生文件写入新的输出目录，不覆盖原件。
- `file_editor info app.apk` 记录大小、类型与 SHA-256。
- `command -v jadx apktool apkeditor smali baksmali cstool file_editor` 核对当前环境。
- Debian 还提供 `aapt`、`aapt2`、`apksigner`、`zipalign`、`dexdump`。使用前以命令退出码与实际输出确认结果，不把已下载等同于已安装。

## 按目标选择命令

| 目标 | 命令 |
| --- | --- |
| ZIP/APK 条目 | `file_editor zip app.apk` |
| 导出指定条目 | `file_editor zip app.apk --entry classes.dex --output classes.dex` |
| Java/Kotlin 逻辑 | `jadx -d java_out app.apk` |
| Manifest、资源、Smali 解码 | `apktool d app.apk -o decoded` |
| APKEditor 资源解码 | `apkeditor d -i app.apk -o resource_out` |
| APKEditor 重建／合并分包 | `apkeditor b -i resource_out -o rebuilt.apk` / `apkeditor m -i splits -o merged.apk` |
| DEX 反汇编／汇编 | `baksmali d classes.dex -o smali_out` / `smali a smali_out -o new.dex` |
| 资源和二进制 XML（Debian） | `aapt2 dump resources app.apk` / `aapt2 dump xmltree app.apk --file AndroidManifest.xml` |
| ELF 头、段、节与依赖 | `file_editor elf libsample.so` |
| 指令反汇编 | `cstool arm64 c0035fd6 1000`；ARM 用 `arm`，Thumb 用 `thumb`，x86 用 `x32` 或 `x64` |
| 十六进制查看 | `file_editor hex libsample.so --offset 0x100 --length 64` |
| 精确字节修改 | `file_editor patch libsample.so --offset 0x100 --expect 00000000 --replace 01000000 --output patched.so` |

`file_editor patch` 验证原字节与长度后输出新文件；偏移是文件偏移，不是 ELF 虚拟地址。根据 ELF program headers 换算后再修改。修改 DEX 使用 Smali 后重汇编，修改资源使用 APKEditor 或 Apktool 后重建，不直接破坏格式校验。

## 回编译与签名

Debian 的 `apktool b decoded -o rebuilt.apk` 会选用当前环境的原生 `aapt2`，不使用 JAR 内的其他架构程序。Alpine 的资源编辑与重建使用对应的 `apkeditor d/b`，不要混用两个工具的输出目录。

对 APK 执行顺序固定为重建 → 对齐 → 签名 → 验签：

```sh
zipalign 4 rebuilt.apk aligned.apk
apksigner sign --ks signing.jks --out signed.apk aligned.apk
apksigner verify --verbose --print-certs signed.apk
zipalign -c 4 signed.apk
```

需要未压缩原生库的 16 KiB 页对齐时，先检查 `zipalign -h` 是否包含 `-P`，支持后使用 `-P 16` 完成对齐与检查；普通 ZIP 条目对齐不等同于原生库页对齐。

密钥路径由用户指定，密码通过交互或工具的环境变量选项输入，不写进命令历史或分析报告。不要复用 Skill 内的共享签名密钥。

## 验证与交付

先追踪 Manifest 入口、实际类／方法、Smali 或 JNI 调用，再判断要修改的位置。JADX 的反编译错误需回到 Smali 核对。命令失败保留原始错误与部分产物；不得把部分反编译当作完整成功。

完成时交付原始文件哈希、实际工具版本、可复现命令、修改点、输出路径与验签结果。需要设备安装验证时使用应用已有的安装／手机操作入口，单独记录运行结果。
