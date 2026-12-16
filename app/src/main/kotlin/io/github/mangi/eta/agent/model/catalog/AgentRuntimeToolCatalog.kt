package io.github.mangi.eta.agent.model.catalog

import io.github.mangi.eta.agent.artseek.ArtseekProtocol
import org.json.JSONArray
import org.json.JSONObject

internal object AgentRuntimeToolCatalog {
    fun appendTo(tools: JSONArray) {
        tools.put(AgentToolSchema.function(ArtseekProtocol.TOOL,
            "只读查询正在运行的 Android 应用原生 View 树和 ART 对象。需要 Root 与应用运行时透视开关；不注入、不调用目标方法。" +
                "先 roots/tree 观察页面或 instances 查对象，再用 query/dumpobj/whorefs/strsearch 读取数据。" +
                "package_name 或 pid 选定目标；ping/calibrate 不需要目标。原生 addr 只用于查询，不是 tap_element 节点 ID；坐标点击用 screen。" +
                "params 为 Artseek 原生参数：tree={onlyFocused,maxDepth,rootAddr}；instances={type,limit}；" +
                "dumpobj={addr,expectedClass,depth,maxArrayItems}；whorefs={addr,limit}；strsearch={needle,limit}；" +
                "query={root:{kind:activity|view|scan|addr,...},steps:[{op:field|index|first|where|select|dump|ref|view_meta|parent|find_owner|crawl,...}],collection}。" +
                "批量读取用 batch={queries:[{id,op,params}]}。进程重启或 STALE_REF 后重新获取地址。",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("action", JSONObject().put("type", "string").put("enum", JSONArray(ArtseekProtocol.actions)))
                .put("package_name", JSONObject().put("type", "string").put("maxLength", 255))
                .put("pid", JSONObject().put("type", "integer").put("minimum", 1))
                .put("params", JSONObject().put("type", "object"))
                .put("max_nodes", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 500))
                .put("timeout_ms", JSONObject().put("type", "integer").put("minimum", 500).put("maximum", 25_000)))
                .put("required", JSONArray().put("action")).put("additionalProperties", false)))
    }
}
