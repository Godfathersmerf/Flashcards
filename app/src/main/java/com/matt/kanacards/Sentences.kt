package com.matt.kanacards

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** What a sentence card asks for. The label starts the rule's name, so results can be added up by form. */
enum class Form(val id: String, val label: String) {
    NEG("neg", "Negative"), PAST("past", "Past"), WANT("want", "Want to"), POLITE("pol", "Polite"),
    PAST_NEG("pneg", "Past negative"), DONT_WANT("dwant", "Don't want to"), AND("te", "And then"),
    PLEASE("please", "Please do"), NOW("ing", "Doing now"),
    ADJ_NEG("adjneg", "Adjective negative"), ADJ_PAST("adjpast", "Adjective past"), ADJ_PAST_NEG("adjpneg", "Adjective past negative"),
    PARTICLE("part", "Particles");

    companion object { val VERB = entries.take(9); val ADJ = entries.subList(9, 12) }
}

/** One sentence as shown: the answer goes in the gap between [pre] and [post]. */
data class Sentence(
    val pre: String, val answer: String, val post: String,
    val cue: String, val help: String, val kana: String, val english: String, val why: String,
) {
    val text get() = pre + answer + post
}

/** The explanation shown before the first card of a form. */
data class Intro(val title: String, val example: String, val lines: List<String>)

/** Makes the forms of verbs and adjectives. Works on kanji and on kana. */
object Conjugate {
    // The last kana before ない, the one before ます, and the て form.
    private val ENDINGS = mapOf(
        'う' to Triple("わ", "い", "って"), 'く' to Triple("か", "き", "いて"), 'ぐ' to Triple("が", "ぎ", "いで"),
        'す' to Triple("さ", "し", "して"), 'つ' to Triple("た", "ち", "って"), 'ぬ' to Triple("な", "に", "んで"),
        'ぶ' to Triple("ば", "び", "んで"), 'む' to Triple("ま", "み", "んで"), 'る' to Triple("ら", "り", "って"),
    )

    /** [type]: g for verbs like 飲む, i for verbs like 食べる that drop る, s for する, k for 来る. */
    fun verb(word: String, type: String, form: Form): String {
        val stem = word.dropLast(1)
        val a: String; val i: String; val te: String
        when (type) {
            "s" -> { a = "し"; i = "し"; te = "して" }
            "k" -> { val kana = word == "くる"; a = if (kana) "こ" else stem; i = if (kana) "き" else stem; te = i + "て" }
            "i" -> { a = stem; i = stem; te = stem + "て" }
            else -> {
                val e = ENDINGS.getValue(word.last())
                a = if (word == "ある") "" else stem + e.first
                i = stem + e.second
                te = stem + if (word == "行く" || word == "いく") "って" else e.third
            }
        }
        return when (form) {
            Form.NEG -> a + "ない"
            Form.PAST -> te.dropLast(1) + if (te.endsWith("て")) "た" else "だ"
            Form.WANT -> i + "たい"
            Form.POLITE -> i + "ます"
            Form.PAST_NEG -> a + "なかった"
            Form.DONT_WANT -> i + "たくない"
            Form.AND -> te
            Form.PLEASE -> te + "ください"
            Form.NOW -> te + "いる"
            else -> error("$form isn't a verb form")
        }
    }

    fun adjective(word: String, form: Form): String {
        val na = word == "元気" || word == "げんき"
        val stem = if (word == "いい") "よ" else word.dropLast(1)
        return when (form) {
            Form.ADJ_NEG -> if (na) word + "じゃない" else stem + "くない"
            Form.ADJ_PAST -> if (na) word + "だった" else stem + "かった"
            Form.ADJ_PAST_NEG -> if (na) word + "じゃなかった" else stem + "くなかった"
            else -> error("$form isn't an adjective form")
        }
    }
}

/**
 * The words and sentences the 文 tab builds its cards from, read from "sentences" in cards.json.
 * What gets reviewed is a rule, such as "Past (む verbs)", not one sentence: each time a rule comes
 * up it uses another word you've met in the Words tab, or another sentence.
 */
class Bank(o: JSONObject) {
    private class Verb(val word: String, val kana: String, val type: String, val english: Any, val skip: Set<String>, val sentences: List<List<String>>)
    private class Item(val word: String, val make: (Int) -> Sentence, val count: Int)
    class Rule(val form: Form, val name: String, internal val items: List<Any>)

    val perDay = o.optInt("perDay", 10)
    val intros: Map<Form, Intro> = o.getJSONObject("intros").let { all ->
        Form.entries.associateWith { f -> all.getJSONObject(f.id).let { Intro(it.getString("title"), it.getString("x"), it.getJSONArray("lines").strings()) } }
    }
    private val verbs = o.getJSONArray("verbs").objects().map { v ->
        Verb(v.getString("w"), v.getString("k"), v.getString("t"), v.get("en"), v.getJSONArray("skip").strings().toSet(), v.getJSONArray("s").lists())
    }
    private val and = o.getJSONArray("and").lists()
    private val adjectives = o.getJSONArray("adjectives").lists()
    private val particles = o.getJSONArray("particles").objects()
    val verbWords = verbs.map { it.word }

    /** Every rule, in the order they're taught. */
    val rules: List<Rule> = buildList {
        for (f in Form.VERB) for ((group, vs) in verbs.filter { fits(it, f) }.groupBy { group(it, f) }) {
            add(Rule(f, "${f.label} ($group)", vs.map { v -> Item(v.word, { n -> verbCard(v, f, n) }, if (f == Form.AND) and.count { it[0] == v.word } else v.sentences.size) }))
        }
        for (f in Form.ADJ) for ((group, xs) in adjectives.groupBy { when (it[0]) { "いい", "元気" -> it[0]; else -> "い type" } }) {
            add(Rule(f, "${f.label} ($group)", xs.map { a -> Item(a[0], { adjectiveCard(a, f) }, 1) }))
        }
        for ((name, ps) in particles.groupBy { it.getString("rule") }) {
            add(Rule(Form.PARTICLE, "Particles ($name)", ps.map { p -> Item(p.getString("verb"), { particleCard(p) }, 1) }))
        }
    }
    private val byName = rules.associateBy { it.name }
    fun rule(name: String) = byName.getValue(name)

    /** Whether you've met a word this rule can use. */
    fun ready(rule: Rule, met: (String) -> Boolean) = rule.items.any { met((it as Item).word) }

    /** The rule's sentence number [turn]. The next number always changes the word, or the sentence when only one word fits. */
    fun sentence(rule: Rule, turn: Int, met: (String) -> Boolean): Sentence {
        val all = rule.items.map { it as Item }
        val items = all.filter { met(it.word) }.ifEmpty { all }
        val item = items[turn % items.size]
        return item.make((turn / items.size) % item.count)
    }

    /** Every sentence a rule can make, for the tests. */
    fun everySentence(rule: Rule) = rule.items.map { it as Item }.flatMap { i -> (0 until i.count).map { i.make(it) } }

    private fun fits(v: Verb, f: Form) = if (f == Form.AND) and.any { it[0] == v.word } else f.id !in v.skip

    /** Verbs in one group change the same way in this form. */
    private fun group(v: Verb, f: Form): String = when {
        v.type == "i" -> "食べる type"
        v.type != "g" -> v.word
        f == Form.NEG || f == Form.PAST_NEG -> if (v.word == "ある") v.word else "most verbs"
        f == Form.PAST || f == Form.AND || f == Form.PLEASE || f == Form.NOW -> when {
            v.word == "行く" -> v.word
            v.word.last() in "うる" -> "う and る verbs"
            else -> "${v.word.last()} verbs"
        }
        else -> "most verbs"
    }

    private fun english(v: Verb, f: Form): String {
        if (v.english is JSONObject) return v.english.getString(f.id)
        val (base, past, now) = (v.english as JSONArray).strings()
        return when (f) {
            Form.NEG -> "don't $base"; Form.PAST -> past; Form.WANT -> "want to $base"
            Form.PAST_NEG -> "didn't $base"; Form.DONT_WANT -> "don't want to $base"; Form.NOW -> "am $now"
            else -> base
        }
    }

    private fun verbCard(v: Verb, f: Form, n: Int): Sentence {
        val answer = Conjugate.verb(v.word, v.type, f)
        val kana = Conjugate.verb(v.kana, v.type, f)
        val why = "${v.word} → $answer"
        if (f == Form.AND) {
            val x = and.filter { it[0] == v.word }[n]
            return Sentence(x[1], answer, "、${x[3]}。", "${v.word} → ${x[5]}, and then…", v.kana, "${x[2]}$kana、${x[4]}", "I ${x[5]} and ${x[6]}.", why)
        }
        val (jp, jpKana, en) = v.sentences[n]
        val e = english(v, f)
        val please = f == Form.PLEASE
        // More than one form can mean the same in English (飲まない, 飲みません), so the card says which it wants.
        val tag = when { please -> ""; f == Form.POLITE -> " · polite form"; else -> " · casual form" }
        val mark = when { f == Form.POLITE -> " (polite)"; "(past)" in e -> " (past)"; else -> "" }
        return Sentence(
            jp, answer, "。", "${v.word} → ${if (please) "please " else ""}$e", v.kana + tag, jpKana + kana,
            (if (please) "Please " else "I ") + en.replace("_", e.replace(" (past)", "")) + "." + mark, why,
        )
    }

    private fun adjectiveCard(a: List<String>, f: Form): Sentence {
        val (word, kana, jp, jpKana, en) = a
        val many = word == "多い"
        val be = when (f) {
            Form.ADJ_NEG -> if (many) "aren't" else "isn't"
            Form.ADJ_PAST -> if (many) "were" else "was"
            else -> if (many) "weren't" else "wasn't"
        }
        val answer = Conjugate.adjective(word, f)
        return Sentence(jp, answer, "。", "$word → $be ${en.substringAfter("_ ")}", "$kana · casual form", jpKana + Conjugate.adjective(kana, f), en.replace("_", be) + ".", "$word → $answer")
    }

    private fun particleCard(p: JSONObject) = Sentence(
        p.getString("pre"), p.getString("a"), p.getString("post"), "を, で or に?", p.getString("en"), p.getString("k"), p.getString("en"), p.getString("why"),
    )

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
    private fun JSONArray.lists() = (0 until length()).map { getJSONArray(it).strings() }
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
}

/** The 文 tab's sentences for this person: which words they've met, and which explanations they've read. */
object Sentences {
    /** The tab opens once this many verbs have been studied in the Words tab. */
    const val VERBS_NEEDED = 5

    fun met(c: Context): (String) -> Boolean = { Srs.has(c, CardStore.WORDS + "|" + it) }
    fun verbsMet(c: Context, bank: Bank) = bank.verbWords.count(met(c))
    fun locked(c: Context, bank: Bank) = verbsMet(c, bank) < VERBS_NEEDED

    /** The sentence a rule shows now. It stays the same until the card is answered. */
    fun now(c: Context, deck: Deck, card: Card, ahead: Int = 0): Sentence =
        deck.bank!!.let { it.sentence(it.rule(card.front), Srs.turn(c, deck, card) + ahead, met(c)) }

    private fun prefs(c: Context) = c.getSharedPreferences("sentences", Context.MODE_PRIVATE)

    /** The explanation to show before this card, or null once it has been read. */
    fun intro(c: Context, deck: Deck, card: Card): Intro? {
        val form = deck.bank!!.rule(card.front).form
        return if (prefs(c).getBoolean(form.id, false)) null else deck.bank.intros[form]
    }
    fun introRead(c: Context, deck: Deck, card: Card) = prefs(c).edit().putBoolean(deck.bank!!.rule(card.front).form.id, true).apply()

    /** What the speaker may be asked to say today, including after a miss, so the clips can be saved ahead. */
    fun upcoming(c: Context): List<String> {
        val decks = CardStore.decks(c)
        val i = decks.indexOfFirst { it.bank != null }
        if (i < 0) return emptyList()
        return Srs.todaysQueue(c, decks[i], i).map { decks[i].cards[it] }.flatMap { card -> (0..1).map { now(c, decks[i], card, it).text } }.distinct()
    }
}
