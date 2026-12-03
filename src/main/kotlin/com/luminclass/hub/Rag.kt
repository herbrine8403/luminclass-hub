package com.luminclass.hub

import org.slf4j.LoggerFactory

/**
 * 带引用的问答。
 *
 * 不做向量库：一学期的转写大概几十万字，手机上跑 embedding 既慢又占内存，
 * 而 SQLite 的 FTS5 已经能覆盖「我记得他讲过浮力」这类检索。
 * 真值钱的是**引用**——答案里每个结论都能点回原句，老师才敢信。
 *
 * 中文没有空格，问题得先切成候选词。这里不引分词库（几十 MB），
 * 改用「2~3 字滑窗 + 停用词表」，召回够用，代价是偶尔多出几条无关命中，
 * 而无关命中只是浪费几百 token，不会污染结论——最终由模型按片段作答。
 */
object Rag {
    private val log = LoggerFactory.getLogger(Rag::class.java)

    private val STOP = setOf(
        "什么", "怎么", "为什么", "哪些", "哪个", "多少", "有没有", "是不是", "可以", "我们",
        "他们", "这个", "那个", "一下", "时候", "今天", "昨天", "明天", "然后", "还有", "以及",
        "关于", "如何", "是否", "请问", "老师", "同学", "上课", "讲了", "说过", "提到", "内容",
        "那节", "节课", "怎么", "解释", "一下", "这节", "那堂课", "讲了什么", "是什么", "怎么样"
    )

    data class Hit(val lessonId: String, val date: String, val className: String, val subject: String, val atMs: Long, val text: String)

    fun ask(question: String, classId: String?, date: String?): AskResponseV2 {
        val q = question.trim()
        if (q.length < 2) return AskResponseV2(ok = false, answer = "问题太短了，多打几个字")

        // 「布置了什么作业」是最高频的问题，但它问的不是某句话，而是一张表。
        // 走检索只会命中老师念作业的那半句，还不如直接查作业表。
        if (isAssignmentIntent(q)) {
            assignmentAnswer(classId, date)?.let { return it }
        }

        val terms = terms(q)
        val hits = retrieve(terms, classId, date)
        if (hits.isEmpty()) {
            return AskResponseV2(ok = false, answer = "没有在课堂记录里找到和「$q」相关的内容。换个说法，或者去搜索页直接翻原句。")
        }

        val citations = hits.map {
            Citation(lessonId = it.lessonId, date = it.date, subject = it.subject, atMs = it.atMs, text = it.text.take(160))
        }

        if (!Llm.available()) {
            // 没有模型时不要假装能回答：直接把最相关的几句原话摆出来，标好出处。
            val body = hits.take(4).mapIndexed { i, h ->
                "[${i + 1}] ${h.date} ${h.subject}：${h.text.take(120)}"
            }.joinToString("\n")
            return AskResponseV2(
                ok = true,
                answer = "还没配模型，先把最相关的几句原话列在这里：\n\n$body",
                citations = citations,
                model = "local"
            )
        }

        val context = hits.take(8).mapIndexed { i, h ->
            "[${i + 1}] ${h.date} ${h.className} ${h.subject} ${mmss(h.atMs)}\n${h.text.take(300)}"
        }.joinToString("\n\n")

        val answer = runCatching {
            Llm.chat(
                system = """
                    你是任课老师的课堂记录助理。规则：
                    1. 只依据给出的课堂片段回答，不要用片段之外的知识补充；
                    2. 每个结论后面用 [编号] 标注来源，可以多个，如 [1][3]；
                    3. 片段不足以回答时，直接说「记录里没有讲到」，不要推测；
                    4. 用简洁的中文，不分点就一两段话，不要复述片段原文。
                """.trimIndent(),
                user = "课堂片段：\n$context\n\n问题：$q",
                maxTokens = 700,
                bucket = "ask"
            )
        }.getOrElse {
            log.warn("ask failed: {}", it.message)
            return AskResponseV2(
                ok = false,
                answer = "模型调用失败：${it.message ?: "未知错误"}",
                citations = citations,
                model = "local"
            )
        }

        return AskResponseV2(ok = true, answer = answer, citations = citations, model = Llm.modelName())
    }

    // ---------------------------------------------------------------- 检索

    private fun isAssignmentIntent(q: String): Boolean =
        listOf("作业", "任务", "布置").any { it in q } &&
            listOf("什么", "哪些", "多少", "有没有", "哪几").any { it in q }

    /**
     * 直接读作业表回答。
     *
     * 有日期就取那天的，没有就取还没做完的最近 10 条——
     * 「布置了什么作业」在周五问的时候，答案本来就不该限定在某一天。
     */
    private fun assignmentAnswer(classId: String?, date: String?): AskResponseV2? {
        val all = Assignments.list(classId, includeDone = false)
        val picked = if (date.isNullOrBlank()) all.take(10) else {
            val near = all.filter { it.dueDate == null || it.dueDate >= date }
            (near.ifEmpty { all }).take(10)
        }
        if (picked.isEmpty()) {
            return AskResponseV2(
                ok = true,
                answer = "作业表里没有未完成的条目。可能是还没录入——在「作业」页可以手动加，也可以点「从课堂里抽取」。",
                model = "local"
            )
        }
        val body = picked.joinToString("\n") { a ->
            val due = a.dueDate?.let { "（$it 前）" } ?: ""
            "· ${a.subject.ifBlank { "未分科" }}：${a.text}$due"
        }
        return AskResponseV2(
            ok = true,
            answer = "作业表里共 ${picked.size} 条未完成：\n\n$body\n\n数据来自作业页，勾选完成会自动消失。",
            model = "local"
        )
    }

    /**
     * 把问题切成候选词：中文 2~3 字滑窗，英文/数字按词。
     *
     * 关键细节：**不能只按长度取前 N 个**。
     * 「浮力那节课老师是怎么解释的」里 3 字滑窗能切出十个词（力那节 / 那节课 / 节课老 …），
     * 按长度排序后「浮力」这个真正有信息量的 2 字词会被挤掉，
     * 结果检索零命中，页面回一句「没找到」——这种 bug 在测试里只要问一句就能暴露。
     *
     * 所以给每个词打权重：出现在片段开头的词更像主题词，2 字词保留一定配额。
     */
    internal fun terms(q: String): List<String> {
        val scored = LinkedHashMap<String, Int>()

        fun add(t: String, w: Int) {
            if (t in STOP) return
            scored[t] = maxOf(scored[t] ?: 0, w)
        }

        Regex("[A-Za-z0-9_]{2,}").findAll(q).forEach { add(it.value.lowercase(), 4) }

        Regex("[\\u4e00-\\u9fa5]+").findAll(q).forEach { m ->
            val run = m.value
            for (n in intArrayOf(2, 3)) {
                if (run.length < n) continue
                for (i in 0..run.length - n) {
                    val t = run.substring(i, i + n)
                    // 片段首词、以及紧跟在标点/空格后的词权重更高
                    add(t, if (i == 0) 3 else 2)
                }
            }
        }

        val sorted = scored.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
            .map { it.key }

        // 2 字词至少保 3 个：中文里最像「学科概念」的往往就是两个字
        val two = sorted.filter { it.length <= 2 }.take(3)
        val rest = sorted.filter { it !in two }.take(8)
        return (two + rest).distinct().take(10)
    }

    private fun retrieve(terms: List<String>, classId: String?, date: String?): List<Hit> {
        val from = date?.takeIf { it.isNotBlank() }?.let {
            // 精确某天时放宽到前后 7 天：老师问「上周讲的浮力」也能命中
            runCatching { java.time.LocalDate.parse(it).minusDays(7).toString() }.getOrNull()
        }
        val to = date?.takeIf { it.isNotBlank() }?.let {
            runCatching { java.time.LocalDate.parse(it).plusDays(1).toString() }.getOrNull()
        }

        val scored = LinkedHashMap<Long, Pair<Int, Hit>>()
        terms.forEach { t ->
            val hits = runCatching {
                LessonStore.search(t, classId = classId, from = from, to = to, limit = 20)
            }.getOrElse { emptyList() }
            hits.forEach { h ->
                val key = h.segmentId
                val prev = scored[key]
                scored[key] = if (prev == null) 1 to Hit(h.lessonId, h.date, h.className, h.subject, h.atMs, h.snippet)
                else (prev.first + 1) to prev.second
            }
        }

        return scored.entries
            .sortedWith(compareByDescending<Map.Entry<Long, Pair<Int, Hit>>> { it.value.first }.thenByDescending { it.value.second.date })
            .take(12)
            .map { it.value.second }
    }

    private fun mmss(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }
}
