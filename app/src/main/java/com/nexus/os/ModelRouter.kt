package com.nexus.os

internal data class ModelRoute(val effort:String,val reason:String)

internal object ModelRouter {
    private val levels=listOf("none","minimal","low","medium","high","xhigh")
    private val greetings=setOf("مرحبا","اهلا","أهلا","السلام عليكم","هاي","hello","hi","hey","thanks","شكرا","شكراً")
    private val complex=Regex("(?i)\\b(debug|diagnose|architecture|refactor|audit|backtest|security|compare|analyze|analyse|investigate|implement|design|trade|trading|risk)\\b|حلل|تحليل|قارن|مقارنة|استراتيجي|اختبار|تداول|مخاطر|تصحيح|إصلاح|اصلاح|هندسة|معمارية|تطوير|برمج|نفذ|نفّذ|ابحث")
    private val definition=Regex("(?i)^(what is |what does |define |شو يعني |ما معنى |ماذا يعني )[^\\n]{1,120}[؟?]?$")
    fun choose(enabled:Boolean,localOnly:Boolean,attached:Boolean,prompt:String,supported:List<String>,manual:String,default:String):ModelRoute {
        val fallback=manual.takeIf{it in supported}?:default.takeIf{it in supported}?:supported.firstOrNull().orEmpty()
        if(!enabled)return ModelRoute(fallback,"MANUAL")
        if(localOnly)return ModelRoute(fallback,"LOCAL_ONLY")
        if(attached||ChatPresentation.isCommand(prompt)||ChatPresentation.isGmgnSnapshot(prompt))return ModelRoute(fallback,"PRESERVE")
        val q=prompt.trim()
        if(q.length>600||complex.containsMatchIn(q)){
            val rank=levels.indexOf(fallback)
            // Do not infer the meaning of unrecognized provider-specific levels.
            if(rank<0)return ModelRoute(fallback,"DEFAULT")
            val target=listOf("high","medium").firstOrNull{it in supported&&levels.indexOf(it)>rank}
            return ModelRoute(target?:fallback,"COMPLEX")
        }
        if(q.trimEnd('!','?','؟','.').lowercase(java.util.Locale.ROOT) in greetings||definition.matches(q)){
            val target=listOf("low","minimal","none").firstOrNull{it in supported&&levels.indexOf(fallback)>=levels.indexOf(it)}
            return ModelRoute(target?:fallback,"SIMPLE")
        }
        return ModelRoute(fallback,"DEFAULT")
    }
}
