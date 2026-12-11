# HAR 离线工具

此包带 `scripts/har_filter.py`、`har_analyze.py`、`har_validate.py` 和共享模块 `har_utils.py`。它们使用 Python 标准库处理已有文件；不发起 HTTP 请求。

## 让脚本进入所选 Linux 工作区

1. 用 `skills_read_resource` 按需读取本包的四个 `scripts/*.py` 文本，较长脚本使用足够的 `maxChars` 并确认返回完整。
2. 用 `write_file` 写入本次任务 Linux 工作目录的 `scripts/`，显式选择 `environment=linux`。四个脚本保持同目录，因为主程序会导入 `har_utils`。
3. 用 `terminal` 在同一 Linux 目录执行，先检查 `python3 --version`。输入 HAR 也需位于该环境可见的路径。

这能避免把 Android 的应用私有目录直接当作 Linux 路径。已导出同版本脚本时复用，不必每次重新写入。

## 命令与含义

```sh
python3 scripts/har_filter.py recording.har --output filtered.har --stats
python3 scripts/har_analyze.py filtered.har --output analysis.json
python3 scripts/har_validate.py api_client.py analysis.json --output validation.json
```

- `har_filter.py` 按 URL、方法、内容类型等启发式规则过滤，输出过滤统计；原始 HAR 继续保留，用来核对遗漏。
- `har_analyze.py` 从请求中整理接口、参数、认证与分页线索；结果需要回到捕获条目核对。
- `har_validate.py` 静态对照已有 Python 客户端和接口摘要，低于其内置评分时以非零状态退出；该评分不代表已执行请求、登录或业务成功。
- `har_utils.py` 由同目录脚本导入，没有独立任务入口。

HAR 可能包含会话与请求数据，交付摘要时仅选本次问题需要的字段。需要请求重放时，使用当前任务的实际请求与账户状态单独验证。
