package com.nightread.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class WordGloss(
    val token: String,
    val lemma: String?,
    val translation: String?
)

enum class DictionaryDirection {
    EN_RU,
    RU_EN,
    UNKNOWN
}

data class DictionaryLookupResult(
    val query: String,
    val normalizedQuery: String,
    val matchedLemma: String?,
    val translation: String?,
    val isPhrase: Boolean = false,
    val wordBreakdown: List<WordGloss> = emptyList(),
    val dictionaryAvailable: Boolean = true,
    val direction: DictionaryDirection = DictionaryDirection.UNKNOWN
)

object DictionaryDownloader {
    private const val TAG = "DictionaryDownloader"
    private const val DICT_URL = "https://raw.githubusercontent.com/danpla/dict/master/en-ru.sqlite"
    const val DICT_DIR = "dictionary"
    const val DICT_FILE_NAME = "en-ru.sqlite"

    private val CLEAN_EDGE_PUNCTUATION = Regex("^[\\p{Punct}«»„“”‘’—–…]+|[\\p{Punct}«»„“”‘’—–…]+$")

    private val COMMON_EN_RU: Map<String, String> = mapOf(
        // Pronouns & determiners & auxiliaries
        "i" to "я",
        "you" to "ты, вы",
        "he" to "он",
        "she" to "она",
        "it" to "оно, это",
        "we" to "мы",
        "they" to "они",
        "me" to "мне, меня",
        "him" to "его, ему",
        "her" to "её, ей",
        "us" to "нас, нам",
        "them" to "их, им",
        "my" to "мой, моя, моё",
        "your" to "твой, ваш",
        "his" to "его",
        "its" to "его, её (о предмете)",
        "our" to "наш",
        "their" to "их",
        "this" to "этот, эта, это",
        "that" to "тот, что, чтобы",
        "these" to "эти",
        "those" to "те",
        "who" to "кто, который",
        "whom" to "кого, кому",
        "whose" to "чей",
        "which" to "который, какой",
        "what" to "что, какой",
        "where" to "где, куда",
        "when" to "когда",
        "why" to "почему, зачем",
        "how" to "как",
        "all" to "все, всё, весь",
        "some" to "некоторый, несколько",
        "any" to "любой, какой-нибудь",
        "many" to "много, многие",
        "much" to "много",
        "more" to "больше, более",
        "most" to "большинство, наиболее",
        "few" to "мало, несколько",
        "little" to "маленький, мало",
        "other" to "другой",
        "another" to "другой, ещё один",
        "each" to "каждый",
        "every" to "каждый, всякий",
        "both" to "оба, обе",
        "such" to "такой",
        "same" to "такой же, тот же",
        "own" to "собственный, владеть",
        "self" to "сам, себя",
        "nothing" to "ничто, ничего",
        "something" to "что-то, нечто",
        "everything" to "всё",
        "anything" to "что угодно",
        "someone" to "кто-то",
        "anyone" to "кто-нибудь, любой",
        "everyone" to "все, каждый",
        "nobody" to "никто",
        // Prepositions, conjunctions, adverbs
        "the" to "определённый артикль",
        "a" to "неопределённый артикль",
        "an" to "неопределённый артикль",
        "and" to "и, а",
        "or" to "или",
        "but" to "но, однако",
        "nor" to "ни, также не",
        "if" to "если, ли",
        "then" to "тогда, затем",
        "else" to "ещё, иначе",
        "because" to "потому что",
        "since" to "с тех пор как, так как",
        "while" to "пока, в то время как",
        "although" to "хотя",
        "though" to "хотя, однако",
        "until" to "до тех пор пока не",
        "unless" to "если не",
        "in" to "в, внутри",
        "on" to "на",
        "at" to "у, в, при",
        "to" to "к, в, до",
        "from" to "от, из",
        "of" to "из, о (родительный падеж)",
        "for" to "для, за, в течение",
        "with" to "с, вместе с",
        "without" to "без",
        "by" to "у, рядом, посредством",
        "about" to "о, около, вокруг",
        "into" to "в, внутрь",
        "out" to "из, наружу",
        "through" to "сквозь, через",
        "over" to "над, через, свыше",
        "under" to "под",
        "above" to "над, выше",
        "below" to "ниже, под",
        "between" to "между",
        "among" to "среди",
        "against" to "против",
        "before" to "до, перед, прежде",
        "after" to "после, за",
        "during" to "во время",
        "around" to "вокруг, около",
        "near" to "рядом, близко",
        "far" to "далеко, далёкий",
        "away" to "прочь, вдали",
        "back" to "назад, спина",
        "up" to "вверх",
        "down" to "вниз",
        "here" to "здесь, сюда",
        "there" to "там, туда",
        "now" to "сейчас, теперь",
        "always" to "всегда",
        "never" to "никогда",
        "often" to "часто",
        "sometimes" to "иногда",
        "soon" to "скоро, вскоре",
        "already" to "уже",
        "still" to "всё ещё, тихий",
        "yet" to "ещё, всё же",
        "just" to "только что, просто, справедливый",
        "only" to "только, единственный",
        "even" to "даже, ровный",
        "also" to "также, тоже",
        "too" to "слишком, также",
        "very" to "очень",
        "quite" to "довольно, вполне",
        "rather" to "скорее, довольно",
        "almost" to "почти",
        "enough" to "достаточно",
        "perhaps" to "возможно, может быть",
        "maybe" to "может быть",
        "really" to "действительно",
        "actually" to "на самом деле",
        "suddenly" to "вдруг, внезапно",
        "slowly" to "медленно",
        "quickly" to "быстро",
        "quietly" to "тихо",
        "softly" to "мягко, тихо",
        "silently" to "молча, бесшумно",
        "alone" to "один, одинокий",
        "together" to "вместе",
        "not" to "не",
        // Common idioms & reading phrases
        "of course" to "конечно, разумеется",
        "at least" to "по крайней мере",
        "in fact" to "на самом деле, фактически",
        "by the way" to "кстати, между прочим",
        "once upon a time" to "однажды, давным-давно",
        "no longer" to "больше не",
        "each other" to "друг друга",
        "one another" to "друг друга",
        "right now" to "прямо сейчас",
        "as soon as" to "как только",
        "even though" to "хотя, несмотря на то что",
        "in front of" to "перед, напротив",
        "at last" to "наконец",
        "on the other hand" to "с другой стороны",
        "for example" to "например",
        "as well" to "также",
        "so far" to "пока что, до сих пор",
        "all at once" to "внезапно, все разом",
        // Core verbs
        "be" to "быть, являться",
        "have" to "иметь, обладать",
        "do" to "делать, выполнять",
        "say" to "сказать, говорить",
        "speak" to "говорить, разговаривать",
        "talk" to "разговаривать, беседа",
        "tell" to "рассказать, сказать",
        "ask" to "спрашивать, просить",
        "answer" to "отвечать, ответ",
        "reply" to "отвечать, ответ",
        "whisper" to "шептать, шёпот",
        "shout" to "кричать, крик",
        "cry" to "плакать, кричать, крик",
        "laugh" to "смеяться, смех",
        "smile" to "улыбаться, улыбка",
        "go" to "идти, ехать, уходить",
        "come" to "приходить, приезжать",
        "walk" to "идти пешком, гулять",
        "run" to "бежать, управлять",
        "stand" to "стоять, выдерживать",
        "sit" to "сидеть",
        "lie" to "лежать, лгать, ложь",
        "fall" to "падать, осень",
        "rise" to "подниматься, восход",
        "turn" to "поворачивать, очередь",
        "move" to "двигаться, перемещать",
        "stop" to "останавливаться, остановка",
        "wait" to "ждать",
        "leave" to "покидать, оставлять, уходить",
        "stay" to "оставаться",
        "return" to "возвращаться, возврат",
        "follow" to "следовать, идти за",
        "reach" to "достигать, дотягиваться",
        "enter" to "входить, поступать",
        "open" to "открывать, открытый",
        "close" to "закрывать, близкий",
        "see" to "видеть, понимать",
        "look" to "смотреть, выглядеть, взгляд",
        "watch" to "наблюдать, смотреть, часы",
        "stare" to "пристально смотреть",
        "glance" to "взглянуть, быстрый взгляд",
        "hear" to "слышать",
        "listen" to "слушать",
        "feel" to "чувствовать, ощущать",
        "touch" to "трогать, касаться",
        "think" to "думать, считать",
        "know" to "знать, уметь",
        "understand" to "понимать",
        "believe" to "верить, полагать",
        "remember" to "помнить, вспоминать",
        "forget" to "забывать",
        "wonder" to "удивляться, интересоваться, чудо",
        "dream" to "мечтать, видеть сон, сон",
        "hope" to "надеяться, надежда",
        "wish" to "желать, желание",
        "want" to "хотеть",
        "need" to "нуждаться, необходимость",
        "like" to "нравиться, любить, подобный",
        "love" to "любить, любовь",
        "hate" to "ненавидеть, ненависть",
        "fear" to "бояться, страх",
        "make" to "делать, создавать, заставлять",
        "create" to "создавать, творить",
        "build" to "строить",
        "break" to "ломать, перерыв",
        "take" to "брать, принимать",
        "give" to "давать, дарить",
        "keep" to "держать, сохранять",
        "hold" to "держать, удерживать",
        "bring" to "приносить, приводить",
        "carry" to "нести, носить",
        "send" to "отправлять, посылать",
        "put" to "класть, ставить",
        "set" to "ставить, устанавливать, закат",
        "get" to "получать, становиться",
        "find" to "находить",
        "lose" to "терять, проигрывать",
        "meet" to "встречать",
        "help" to "помогать, помощь",
        "try" to "пытаться, пробовать",
        "begin" to "начинать",
        "start" to "начинать, старт",
        "end" to "заканчивать, конец",
        "finish" to "завершать, финиш",
        "continue" to "продолжать",
        "live" to "жить, живой",
        "die" to "умирать",
        "kill" to "убивать",
        "save" to "спасать, сохранять",
        "protect" to "защищать",
        "fight" to "сражаться, бороться, бой",
        "win" to "побеждать, выигрывать",
        "sleep" to "спать, сон",
        "wake" to "просыпаться, будить",
        "eat" to "есть, кушать",
        "drink" to "пить, напиток",
        "read" to "читать",
        "write" to "писать",
        "learn" to "учиться, узнавать",
        "teach" to "учить, обучать",
        "play" to "играть, пьеса",
        "sing" to "петь",
        "shine" to "сиять, светить",
        "burn" to "гореть, жечь",
        "hide" to "прятать, скрываться",
        "show" to "показывать, показ",
        "seem" to "казаться",
        "appear" to "появляться, казаться",
        "become" to "становиться",
        "mean" to "означать, иметь в виду",
        "use" to "использовать, польза",
        "can" to "мочь, уметь",
        "could" to "мог, бы",
        "may" to "может быть, мочь",
        "might" to "мог бы, могущество",
        "must" to "должен, обязан",
        "shall" to "должен, будет",
        "should" to "следует, должен",
        "will" to "будет, воля, завещание",
        "would" to "бы, хотел бы",
        // Literary & common nouns
        "hello" to "привет, здравствуйте",
        "goodbye" to "до свидания",
        "please" to "пожалуйста",
        "thank" to "спасибо, благодарить",
        "sorry" to "извините, жаль",
        "yes" to "да",
        "no" to "нет",
        "book" to "книга",
        "story" to "история, рассказ",
        "tale" to "сказка, повесть",
        "novel" to "роман, новый",
        "chapter" to "глава",
        "author" to "автор, писатель",
        "page" to "страница",
        "word" to "слово",
        "letter" to "письмо, буква",
        "line" to "строка, линия",
        "sentence" to "предложение, приговор",
        "voice" to "голос",
        "sound" to "звук, звучать",
        "silence" to "тишина, молчание",
        "noise" to "шум",
        "dictionary" to "словарь",
        "language" to "язык",
        "name" to "имя, название",
        "number" to "число, номер",
        "time" to "время, раз",
        "moment" to "момент, мгновение",
        "second" to "секунда, второй",
        "minute" to "минута",
        "hour" to "час",
        "day" to "день",
        "morning" to "утро",
        "evening" to "вечер",
        "night" to "ночь",
        "midnight" to "полночь",
        "dawn" to "рассвет",
        "dusk" to "сумерки",
        "week" to "неделя",
        "month" to "месяц",
        "year" to "год",
        "century" to "век, столетие",
        "today" to "сегодня",
        "tomorrow" to "завтра",
        "yesterday" to "вчера",
        "past" to "прошлое, мимо",
        "future" to "будущее",
        "life" to "жизнь",
        "death" to "смерть",
        "soul" to "душа",
        "spirit" to "дух, настроение",
        "heart" to "сердце",
        "mind" to "ум, разум",
        "memory" to "память, воспоминание",
        "thought" to "мысль",
        "idea" to "идея",
        "secret" to "секрет, тайна",
        "mystery" to "тайна, загадка",
        "truth" to "правда, истина",
        "question" to "вопрос",
        "problem" to "проблема",
        "solution" to "решение",
        "reason" to "причина, разум",
        "chance" to "шанс, случай",
        "fate" to "судьба",
        "destiny" to "судьба, предназначение",
        "world" to "мир, свет",
        "earth" to "земля",
        "land" to "земля, суша, страна",
        "sea" to "море",
        "ocean" to "океан",
        "river" to "река",
        "lake" to "озеро",
        "mountain" to "гора",
        "forest" to "лес",
        "wood" to "лес, дерево, древесина",
        "tree" to "дерево",
        "leaf" to "лист",
        "flower" to "цветок",
        "stone" to "камень",
        "sun" to "солнце",
        "moon" to "луна",
        "star" to "звезда",
        "sky" to "небо",
        "cloud" to "облако, туча",
        "wind" to "ветер",
        "storm" to "буря, шторм",
        "rain" to "дождь",
        "snow" to "снег",
        "ice" to "лёд",
        "water" to "вода",
        "fire" to "огонь",
        "flame" to "пламя",
        "smoke" to "дым, курить",
        "air" to "воздух",
        "light" to "свет, лёгкий, зажигать",
        "darkness" to "тьма, темнота",
        "shadow" to "тень",
        "man" to "мужчина, человек",
        "woman" to "женщина",
        "person" to "человек, личность",
        "people" to "люди, народ",
        "child" to "ребёнок",
        "boy" to "мальчик",
        "girl" to "девочка, девушка",
        "son" to "сын",
        "daughter" to "дочь",
        "mother" to "мать",
        "father" to "отец",
        "brother" to "брат",
        "sister" to "сестра",
        "family" to "семья",
        "friend" to "друг",
        "enemy" to "враг",
        "stranger" to "незнакомец, чужестранец",
        "king" to "король",
        "queen" to "королева",
        "lord" to "лорд, господин",
        "master" to "мастер, хозяин",
        "hero" to "герой",
        "head" to "голова, возглавлять",
        "face" to "лицо, сталкиваться",
        "eye" to "глаз",
        "ear" to "ухо",
        "mouth" to "рот",
        "hand" to "рука (кисть), передавать",
        "arm" to "рука, оружие",
        "finger" to "палец",
        "foot" to "нога (ступня), фут",
        "leg" to "нога",
        "blood" to "кровь",
        "tear" to "слеза, рвать",
        "breath" to "дыхание",
        "house" to "дом",
        "home" to "дом, родной очаг",
        "castle" to "замок",
        "palace" to "дворец",
        "tower" to "башня",
        "room" to "комната, пространство",
        "hall" to "зал, коридор",
        "door" to "дверь",
        "gate" to "ворота",
        "window" to "окно",
        "wall" to "стена",
        "floor" to "пол, этаж",
        "roof" to "крыша",
        "table" to "стол",
        "chair" to "стул",
        "bed" to "кровать, постель",
        "key" to "ключ",
        "mirror" to "зеркало",
        "candle" to "свеча",
        "lamp" to "лампа, фонарь",
        "city" to "город",
        "town" to "городок, город",
        "village" to "деревня",
        "country" to "страна, сельская местность",
        "kingdom" to "королевство",
        "road" to "дорога",
        "street" to "улица",
        "path" to "тропа, путь",
        "bridge" to "мост",
        "ship" to "корабль",
        "boat" to "лодка",
        "car" to "автомобиль",
        "train" to "поезд, тренироваться",
        "plane" to "самолёт, плоскость",
        "horse" to "лошадь",
        "bird" to "птица",
        "wolf" to "волк",
        "dog" to "собака",
        "cat" to "кошка",
        "food" to "еда, пища",
        "bread" to "хлеб",
        "wine" to "вино",
        "gold" to "золото, золотой",
        "silver" to "серебро, серебряный",
        "iron" to "железо",
        "sword" to "меч",
        "crown" to "корона",
        "ring" to "кольцо, звонить",
        "magic" to "магия, волшебный",
        "power" to "сила, власть",
        "strength" to "сила, прочность",
        "weakness" to "слабость",
        "peace" to "мир, покой",
        "war" to "война",
        "battle" to "битва, сражение",
        "victory" to "победа",
        "pain" to "боль",
        "joy" to "радость",
        "sorrow" to "печаль, горе",
        "anger" to "гнев, злость",
        "honor" to "честь",
        "pride" to "гордость",
        "music" to "музыка",
        "song" to "песня",
        "film" to "фильм, плёнка",
        "movie" to "фильм, кино",
        "picture" to "картина, изображение",
        "paper" to "бумага",
        "pen" to "ручка",
        "pencil" to "карандаш",
        "school" to "школа",
        "work" to "работа, работать",
        "money" to "деньги",
        "gift" to "подарок, дар",
        // Adjectives & colors
        "good" to "хороший, добрый",
        "bad" to "плохой",
        "great" to "великий, отличный",
        "big" to "большой",
        "large" to "большой, крупный",
        "small" to "маленький",
        "long" to "длинный, долгий",
        "short" to "короткий",
        "high" to "высокий",
        "tall" to "высокий (о росте)",
        "deep" to "глубокий",
        "wide" to "широкий",
        "narrow" to "узкий",
        "heavy" to "тяжёлый",
        "hard" to "твёрдый, трудный",
        "soft" to "мягкий, тихий",
        "fast" to "быстрый",
        "quick" to "быстрый, скорый",
        "slow" to "медленный",
        "early" to "ранний, рано",
        "late" to "поздний, поздно",
        "new" to "новый",
        "old" to "старый, пожилой",
        "young" to "молодой",
        "ancient" to "древний",
        "warm" to "тёплый",
        "cold" to "холодный",
        "hot" to "горячий, жаркий",
        "cool" to "прохладный, крутой",
        "bright" to "яркий, светлый",
        "dark" to "тёмный",
        "clear" to "ясный, чистый",
        "clean" to "чистый",
        "empty" to "пустой",
        "full" to "полный",
        "true" to "истинный, верный",
        "false" to "ложный",
        "right" to "правый, правильный, право",
        "wrong" to "неправильный, неверный",
        "real" to "настоящий, реальный",
        "strange" to "странный, чужой",
        "silent" to "тихий, безмолвный",
        "quiet" to "тихий, спокойный",
        "loud" to "громкий",
        "strong" to "сильный",
        "weak" to "слабый",
        "free" to "свободный, бесплатный",
        "rich" to "богатый",
        "poor" to "бедный",
        "happy" to "счастливый",
        "sad" to "грустный, печальный",
        "afraid" to "испуганный",
        "angry" to "сердитый, злой",
        "tired" to "уставший",
        "dead" to "мёртвый",
        "alive" to "живой",
        "beautiful" to "красивый, прекрасный",
        "ugly" to "уродливый",
        "kind" to "добрый, вид, род",
        "cruel" to "жестокий",
        "wise" to "мудрый",
        "brave" to "храбрый",
        "golden" to "золотой",
        "color" to "цвет",
        "red" to "красный",
        "blue" to "синий, голубой",
        "green" to "зелёный",
        "yellow" to "жёлтый",
        "black" to "чёрный",
        "white" to "белый",
        "gray" to "серый",
        "grey" to "серый",
        "brown" to "коричневый",
        "pink" to "розовый",
        "orange" to "оранжевый, апельсин",
        "purple" to "фиолетовый, пурпурный"
    )

    private val COMMON_RU_EN: Map<String, String> = mapOf(
        "книга" to "book",
        "глава" to "chapter",
        "страница" to "page",
        "слово" to "word",
        "словарь" to "dictionary",
        "заметка" to "note",
        "закладка" to "bookmark",
        "чтение" to "reading",
        "читать" to "to read",
        "ночь" to "night",
        "день" to "day",
        "утро" to "morning",
        "вечер" to "evening",
        "время" to "time",
        "жизнь" to "life",
        "смерть" to "death",
        "любовь" to "love",
        "сердце" to "heart",
        "душа" to "soul",
        "мысль" to "thought",
        "правда" to "truth",
        "тайна" to "mystery, secret",
        "мир" to "world, peace",
        "дом" to "house, home",
        "город" to "city",
        "лес" to "forest",
        "море" to "sea",
        "река" to "river",
        "небо" to "sky",
        "звезда" to "star",
        "луна" to "moon",
        "солнце" to "sun",
        "свет" to "light",
        "тьма" to "darkness",
        "тень" to "shadow",
        "ветер" to "wind",
        "дождь" to "rain",
        "снег" to "snow",
        "огонь" to "fire",
        "вода" to "water",
        "дорога" to "road",
        "путь" to "path, way",
        "человек" to "person, human",
        "люди" to "people",
        "друг" to "friend",
        "семья" to "family",
        "голос" to "voice",
        "тишина" to "silence",
        "сон" to "dream, sleep",
        "надежда" to "hope",
        "страх" to "fear",
        "сила" to "strength, power"
    )

    private val PAREN_NOTE_REGEX = Regex("\\([^)]*\\)")
    private val SPLIT_TRANSLATION_REGEX = Regex("[,;/]+")
    private val CYRILLIC_WORD_REGEX = Regex("[\\p{IsCyrillic}]+")

    private val INVERTED_EN_RU: Map<String, String> by lazy {
        val grouped = LinkedHashMap<String, LinkedHashSet<String>>()
        for ((en, ruRaw) in COMMON_EN_RU) {
            if (ruRaw.contains("артикль", ignoreCase = true) || ruRaw.contains("родительный падеж", ignoreCase = true)) {
                continue
            }
            val cleaned = ruRaw.replace(PAREN_NOTE_REGEX, " ")
            for (part in cleaned.split(SPLIT_TRANSLATION_REGEX)) {
                val ru = part.trim().lowercase(Locale.ROOT)
                if (ru.length < 2) continue
                if (!ru.any { isCyrillicChar(it) }) continue
                grouped.getOrPut(ru) { LinkedHashSet() }.add(en)
                val ruNoYo = ru.replace('ё', 'е')
                if (ruNoYo != ru) {
                    grouped.getOrPut(ruNoYo) { LinkedHashSet() }.add(en)
                }
            }
        }
        grouped.mapValues { (_, enSet) ->
            enSet.take(4).joinToString(", ")
        }
    }

    private fun isCyrillicChar(ch: Char): Boolean {
        return ch in '\u0400'..'\u04FF' || ch in '\u0500'..'\u052F'
    }

    private fun isLatinChar(ch: Char): Boolean {
        return ch in 'a'..'z' || ch in 'A'..'Z'
    }

    fun detectDirection(text: String): DictionaryDirection {
        var cyrillic = 0
        var latin = 0
        for (ch in text) {
            when {
                isCyrillicChar(ch) -> cyrillic++
                isLatinChar(ch) -> latin++
            }
        }
        return when {
            cyrillic > 0 && cyrillic >= latin -> DictionaryDirection.RU_EN
            latin > 0 -> DictionaryDirection.EN_RU
            else -> DictionaryDirection.UNKNOWN
        }
    }

    fun directionLabel(direction: DictionaryDirection): String {
        return when (direction) {
            DictionaryDirection.EN_RU -> "EN → RU"
            DictionaryDirection.RU_EN -> "RU → EN"
            DictionaryDirection.UNKNOWN -> "EN ↔ RU"
        }
    }

    private val IRREGULAR_FORMS: Map<String, String> = mapOf(
        "am" to "be", "is" to "be", "are" to "be", "was" to "be", "were" to "be", "been" to "be", "being" to "be",
        "has" to "have", "had" to "have", "having" to "have",
        "does" to "do", "did" to "do", "done" to "do", "doing" to "do",
        "said" to "say", "says" to "say", "saying" to "say",
        "went" to "go", "gone" to "go", "goes" to "go", "going" to "go",
        "came" to "come", "comes" to "come", "coming" to "come",
        "saw" to "see", "seen" to "see", "sees" to "see", "seeing" to "see",
        "took" to "take", "taken" to "take", "takes" to "take", "taking" to "take",
        "made" to "make", "makes" to "make", "making" to "make",
        "knew" to "know", "known" to "know", "knows" to "know", "knowing" to "know",
        "thought" to "think", "thinks" to "think", "thinking" to "think",
        "felt" to "feel", "feels" to "feel", "feeling" to "feel",
        "found" to "find", "finds" to "find", "finding" to "find",
        "gave" to "give", "given" to "give", "gives" to "give", "giving" to "give",
        "told" to "tell", "tells" to "tell", "telling" to "tell",
        "spoke" to "speak", "spoken" to "speak", "speaks" to "speak", "speaking" to "speak",
        "wrote" to "write", "written" to "write", "writes" to "write", "writing" to "write",
        "fell" to "fall", "fallen" to "fall", "falls" to "fall", "falling" to "fall",
        "stood" to "stand", "stands" to "stand", "standing" to "stand",
        "heard" to "hear", "hears" to "hear", "hearing" to "hear",
        "kept" to "keep", "keeps" to "keep", "keeping" to "keep",
        "left" to "leave", "leaves" to "leave", "leaving" to "leave",
        "began" to "begin", "begun" to "begin", "begins" to "begin", "beginning" to "begin",
        "got" to "get", "gotten" to "get", "gets" to "get", "getting" to "get",
        "ran" to "run", "runs" to "run", "running" to "run",
        "brought" to "bring", "brings" to "bring", "bringing" to "bring",
        "held" to "hold", "holds" to "hold", "holding" to "hold",
        "sat" to "sit", "sits" to "sit", "sitting" to "sit",
        "slept" to "sleep", "sleeps" to "sleep", "sleeping" to "sleep",
        "woke" to "wake", "woken" to "wake", "wakes" to "wake", "waking" to "wake",
        "broke" to "break", "broken" to "break", "breaks" to "break", "breaking" to "break",
        "ate" to "eat", "eaten" to "eat", "eats" to "eat", "eating" to "eat",
        "forgot" to "forget", "forgotten" to "forget", "forgets" to "forget",
        "hid" to "hide", "hidden" to "hide", "hides" to "hide", "hiding" to "hide",
        "lost" to "lose", "loses" to "lose", "losing" to "lose",
        "met" to "meet", "meets" to "meet", "meeting" to "meet",
        "rose" to "rise", "risen" to "rise", "rises" to "rise", "rising" to "rise",
        "sent" to "send", "sends" to "send", "sending" to "send",
        "sang" to "sing", "sung" to "sing", "sings" to "sing", "singing" to "sing",
        "taught" to "teach", "teaches" to "teach", "teaching" to "teach",
        "understood" to "understand", "understands" to "understand",
        "won" to "win", "wins" to "win", "winning" to "win",
        "children" to "child", "men" to "man", "women" to "woman",
        "feet" to "foot", "better" to "good", "best" to "good",
        "worse" to "bad", "worst" to "bad", "leaves" to "leaf", "lives" to "life"
    )

    fun getDictionaryFile(context: Context): File {
        val dir = File(context.filesDir, DICT_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, DICT_FILE_NAME)
    }

    fun initDictionaryFromAssets(context: Context) {
        val file = getDictionaryFile(context)
        if (file.exists() && file.length() > 0 && isSqliteReadable(file)) {
            return
        }
        try {
            context.assets.open("dictionary.db").use { input ->
                FileOutputStream(file).use { output ->
                    input.copyTo(output)
                }
            }
            if (isSqliteReadable(file)) {
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to copy dictionary.db from assets, seeding built-in sqlite", e)
        }
        createSeededSqliteDictionary(file)
    }

    private fun isSqliteReadable(file: File): Boolean {
        return try {
            val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
            db.use { database ->
                database.rawQuery("SELECT COUNT(*) FROM dict", null).use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) > 0
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun createSeededSqliteDictionary(file: File) {
        try {
            if (file.exists()) file.delete()
            val db = SQLiteDatabase.openOrCreateDatabase(file, null)
            db.execSQL("CREATE TABLE IF NOT EXISTS dict (word TEXT, translation TEXT);")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_word ON dict(word);")
            db.beginTransaction()
            try {
                val stmt = db.compileStatement("INSERT INTO dict (word, translation) VALUES (?, ?);")
                for ((w, t) in COMMON_EN_RU) {
                    stmt.bindString(1, w)
                    stmt.bindString(2, t)
                    stmt.executeInsert()
                }
                for ((w, t) in COMMON_RU_EN) {
                    stmt.bindString(1, w)
                    stmt.bindString(2, t)
                    stmt.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.close()
        } catch (ex: Exception) {
            Log.e(TAG, "Error creating seeded sqlite dictionary", ex)
        }
    }

    fun isDictionaryDownloaded(context: Context): Boolean {
        val file = getDictionaryFile(context)
        return file.exists() && file.length() > 0
    }

    suspend fun lookupOffline(context: Context, rawText: String): DictionaryLookupResult = withContext(Dispatchers.IO) {
        val trimmed = rawText.trim()
        val cleaned = normalizeToken(trimmed)
        val direction = detectDirection(trimmed)
        if (cleaned.isEmpty()) {
            return@withContext DictionaryLookupResult(
                query = rawText,
                normalizedQuery = "",
                matchedLemma = null,
                translation = null,
                dictionaryAvailable = isDictionaryDownloaded(context),
                direction = direction
            )
        }

        initDictionaryFromAssets(context)
        val dictFile = getDictionaryFile(context)
        var db: SQLiteDatabase? = null
        try {
            if (dictFile.exists() && dictFile.length() > 0) {
                db = runCatching {
                    SQLiteDatabase.openDatabase(dictFile.path, null, SQLiteDatabase.OPEN_READONLY)
                }.getOrNull()
            }

            val words = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (words.size <= 1) {
                val (lemma, translation) = lookupSingleWord(db, cleaned, direction)
                return@withContext DictionaryLookupResult(
                    query = rawText,
                    normalizedQuery = cleaned,
                    matchedLemma = lemma,
                    translation = translation,
                    isPhrase = false,
                    dictionaryAvailable = dictFile.exists(),
                    direction = direction
                )
            }

            // First try full phrase / idiom match
            val normalizedPhrase = words.map { normalizeToken(it) }.filter { it.isNotEmpty() }.joinToString(" ")
            val directPhrase = when (direction) {
                DictionaryDirection.RU_EN -> {
                    COMMON_RU_EN[normalizedPhrase]
                        ?: COMMON_RU_EN[normalizedPhrase.replace('ё', 'е')]
                        ?: queryDbExact(db, normalizedPhrase)
                        ?: INVERTED_EN_RU[normalizedPhrase]
                        ?: INVERTED_EN_RU[normalizedPhrase.replace('ё', 'е')]
                }
                else -> {
                    queryDbExact(db, normalizedPhrase)
                        ?: COMMON_EN_RU[normalizedPhrase]
                        ?: COMMON_RU_EN[normalizedPhrase]
                }
            }
            if (!directPhrase.isNullOrBlank()) {
                return@withContext DictionaryLookupResult(
                    query = rawText,
                    normalizedQuery = normalizedPhrase,
                    matchedLemma = normalizedPhrase,
                    translation = directPhrase,
                    isPhrase = true,
                    dictionaryAvailable = dictFile.exists(),
                    direction = direction
                )
            }

            // Word-by-word offline gloss for multi-word selections
            val limitedTokens = words.take(18)
            val glosses = ArrayList<WordGloss>(limitedTokens.size)
            val glossSummaryParts = ArrayList<String>(limitedTokens.size)
            var matchedAny = false

            for (rawToken in limitedTokens) {
                val norm = normalizeToken(rawToken)
                if (norm.isEmpty()) continue
                val tokenDir = detectDirection(norm).let { if (it == DictionaryDirection.UNKNOWN) direction else it }
                val (lemma, translation) = lookupSingleWord(db, norm, tokenDir)
                if (!translation.isNullOrBlank()) {
                    matchedAny = true
                    val primaryMeaning = translation.substringBefore(',').substringBefore(';').trim()
                    glossSummaryParts.add(primaryMeaning)
                } else {
                    glossSummaryParts.add(norm)
                }
                glosses.add(WordGloss(token = norm, lemma = lemma, translation = translation))
            }

            val combinedTranslation = if (matchedAny) {
                glossSummaryParts.joinToString(" ") +
                    if (words.size > limitedTokens.size) " …" else ""
            } else {
                null
            }

            DictionaryLookupResult(
                query = rawText,
                normalizedQuery = normalizedPhrase,
                matchedLemma = null,
                translation = combinedTranslation,
                isPhrase = true,
                wordBreakdown = glosses,
                dictionaryAvailable = dictFile.exists(),
                direction = direction
            )
        } finally {
            runCatching { db?.close() }
        }
    }

    fun formatLookupSummary(result: DictionaryLookupResult): String {
        val sb = StringBuilder()
        if (result.direction != DictionaryDirection.UNKNOWN) {
            sb.append("Направление: ").append(directionLabel(result.direction)).append("\n")
        }
        if (!result.translation.isNullOrBlank()) {
            if (!result.matchedLemma.isNullOrBlank() && !result.matchedLemma.equals(result.normalizedQuery, ignoreCase = true)) {
                sb.append("Базовая форма: ").append(result.matchedLemma).append("\n\n")
            } else if (sb.isNotEmpty()) {
                sb.append("\n")
            }
            if (result.isPhrase && result.wordBreakdown.isNotEmpty()) {
                sb.append("Пословный перевод:\n").append(result.translation).append("\n\n")
                result.wordBreakdown
                    .filter { !it.translation.isNullOrBlank() }
                    .distinctBy { it.token }
                    .forEach { entry ->
                        val lemmaNote = if (!entry.lemma.isNullOrBlank() && entry.lemma != entry.token) {
                            " (${entry.lemma})"
                        } else {
                            ""
                        }
                        sb.append("• ").append(entry.token).append(lemmaNote).append(" — ").append(entry.translation).append("\n")
                    }
            } else {
                sb.append(result.translation)
            }
        } else {
            if (sb.isNotEmpty()) sb.append("\n")
            sb.append("Слово «").append(result.query.trim()).append("» не найдено в локальном словаре.")
        }
        return sb.toString().trim()
    }

    private fun normalizeToken(raw: String): String {
        return raw.trim()
            .replace(CLEAN_EDGE_PUNCTUATION, "")
            .replace('’', '\'')
            .lowercase(Locale.ROOT)
    }

    private fun lookupSingleWord(
        db: SQLiteDatabase?,
        word: String,
        direction: DictionaryDirection = detectDirection(word)
    ): Pair<String?, String?> {
        if (direction == DictionaryDirection.RU_EN) {
            val ruCandidates = generateRussianLemmaCandidates(word)
            for (candidate in ruCandidates) {
                COMMON_RU_EN[candidate]?.let { return candidate to it }
                val noYo = candidate.replace('ё', 'е')
                if (noYo != candidate) {
                    COMMON_RU_EN[noYo]?.let { return candidate to it }
                }
            }
            for (candidate in ruCandidates) {
                queryDbExact(db, candidate)?.let { return candidate to it }
                INVERTED_EN_RU[candidate]?.let { return candidate to it }
                val noYo = candidate.replace('ё', 'е')
                if (noYo != candidate) {
                    queryDbExact(db, noYo)?.let { return noYo to it }
                    INVERTED_EN_RU[noYo]?.let { return noYo to it }
                }
            }
            if (db != null) {
                queryDbReverseRussian(db, ruCandidates)?.let { return it }
                // Prefix fallback for longer Russian inflected words in local SQLite
                if (word.length >= 5) {
                    val stem = word.substring(0, (word.length - 2).coerceAtLeast(4))
                    queryDbPrefix(db, stem)?.let { (matchedWord, trans) ->
                        if (matchedWord.any { isCyrillicChar(it) }) {
                            return matchedWord to trans
                        }
                    }
                    queryDbReverseRussianPrefix(db, stem)?.let { return it }
                }
            }
            return null to null
        }

        val candidates = generateEnglishLemmaCandidates(word)
        for (candidate in candidates) {
            queryDbExact(db, candidate)?.let { return candidate to it }
            COMMON_EN_RU[candidate]?.let { return candidate to it }
        }
        return null to null
    }

    private fun generateEnglishLemmaCandidates(word: String): List<String> {
        val out = LinkedHashSet<String>()
        val w = word.lowercase(Locale.ROOT)
        out.add(w)

        // Strip English possessive
        if (w.endsWith("'s") && w.length > 2) out.add(w.dropLast(2))
        if (w.endsWith("s'") && w.length > 2) out.add(w.dropLast(1))

        IRREGULAR_FORMS[w]?.let { out.add(it) }

        val baseList = out.toList()
        for (b in baseList) {
            if (b.length <= 2) continue
            if (b.endsWith("ies") && b.length > 4) out.add(b.dropLast(3) + "y")
            if (b.endsWith("ves") && b.length > 4) {
                out.add(b.dropLast(3) + "f")
                out.add(b.dropLast(3) + "fe")
            }
            if (b.endsWith("es") && b.length > 3) {
                out.add(b.dropLast(2))
                out.add(b.dropLast(1))
            }
            if (b.endsWith("s") && !b.endsWith("ss") && b.length > 3) {
                out.add(b.dropLast(1))
            }
            if (b.endsWith("ied") && b.length > 4) out.add(b.dropLast(3) + "y")
            if (b.endsWith("ed") && b.length > 3) {
                val stem = b.dropLast(2)
                out.add(stem)
                out.add(stem + "e")
                if (stem.length >= 3 && stem[stem.length - 1] == stem[stem.length - 2]) {
                    out.add(stem.dropLast(1))
                }
            }
            if (b.endsWith("ying") && b.length > 4) out.add(b.dropLast(4) + "ie")
            if (b.endsWith("ing") && b.length > 4) {
                val stem = b.dropLast(3)
                out.add(stem)
                out.add(stem + "e")
                if (stem.length >= 3 && stem[stem.length - 1] == stem[stem.length - 2]) {
                    out.add(stem.dropLast(1))
                }
            }
            if (b.endsWith("ier") && b.length > 4) out.add(b.dropLast(3) + "y")
            if (b.endsWith("iest") && b.length > 5) out.add(b.dropLast(4) + "y")
            if (b.endsWith("er") && b.length > 3) {
                out.add(b.dropLast(2))
                out.add(b.dropLast(1))
            }
            if (b.endsWith("est") && b.length > 4) {
                out.add(b.dropLast(3))
                out.add(b.dropLast(2))
            }
            if (b.endsWith("ily") && b.length > 4) out.add(b.dropLast(3) + "y")
            if (b.endsWith("bly") && b.length > 4) out.add(b.dropLast(1) + "e")
            if (b.endsWith("ly") && b.length > 3) out.add(b.dropLast(2))
        }
        return out.toList()
    }

    private fun generateRussianLemmaCandidates(word: String): List<String> {
        val out = LinkedHashSet<String>()
        val w = word.lowercase(Locale.ROOT)
        out.add(w)
        val noYo = w.replace('ё', 'е')
        if (noYo != w) out.add(noYo)

        val ruSuffixes = listOf(
            "оваться", "иваться", "ться", "тся",
            "иями", "ями", "ами", "ого", "его", "ому", "ему", "ыми", "ими",
            "иях", "ах", "ях", "ой", "ей", "ом", "ем", "ую", "юю",
            "ая", "яя", "ое", "ее", "ые", "ие", "ый", "ий",
            "ил", "ила", "или", "ило", "ал", "ала", "али", "ало",
            "ешь", "ишь", "ет", "ит", "ут", "ют", "ат", "ят", "ем", "им",
            "ов", "ев", "ам", "ям", "а", "я", "у", "ю", "е", "о", "и", "ы", "ь"
        )

        val baseList = out.toList()
        for (b in baseList) {
            if (b.length <= 2) continue
            for (suf in ruSuffixes) {
                if (b.endsWith(suf) && b.length - suf.length >= 2) {
                    val stem = b.dropLast(suf.length)
                    out.add(stem)
                    if (stem.length >= 3) {
                        out.add(stem + "а")
                        out.add(stem + "я")
                        out.add(stem + "ь")
                        out.add(stem + "ть")
                        out.add(stem + "ый")
                        out.add(stem + "ий")
                        out.add(stem + "о")
                    }
                }
            }
        }
        return out.toList()
    }

    private fun queryDbReverseRussian(db: SQLiteDatabase, candidates: List<String>): Pair<String, String>? {
        val searchCandidates = candidates
            .filter { it.length >= 2 && it.any { ch -> isCyrillicChar(ch) } }
            .take(8)
        for (candidate in searchCandidates) {
            val candLower = candidate.lowercase(Locale.ROOT)
            val candNoYo = candLower.replace('ё', 'е')
            val results = LinkedHashMap<String, Int>()
            try {
                val sql = if (candNoYo != candLower) {
                    "SELECT word, translation FROM dict WHERE LOWER(translation) LIKE ? OR LOWER(translation) LIKE ? LIMIT 80"
                } else {
                    "SELECT word, translation FROM dict WHERE LOWER(translation) LIKE ? LIMIT 80"
                }
                val args = if (candNoYo != candLower) {
                    arrayOf("%$candLower%", "%$candNoYo%")
                } else {
                    arrayOf("%$candLower%")
                }
                db.rawQuery(sql, args).use { cursor ->
                    while (cursor.moveToNext()) {
                        val enWord = cursor.getString(0)?.trim().orEmpty()
                        val ruTrans = cursor.getString(1)?.trim().orEmpty()
                        if (enWord.isEmpty() || ruTrans.isEmpty()) continue
                        if (!enWord.any { isLatinChar(it) }) continue
                        val score = scoreRussianReverseMatch(candLower, candNoYo, enWord, ruTrans)
                        if (score > 0) {
                            val existing = results[enWord]
                            if (existing == null || score > existing) {
                                results[enWord] = score
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                continue
            }
            if (results.isNotEmpty()) {
                val topMatches = results.entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.length })
                    .take(4)
                    .map { it.key }
                return candidate to topMatches.joinToString(", ")
            }
        }
        return null
    }

    private fun queryDbReverseRussianPrefix(db: SQLiteDatabase, stem: String): Pair<String, String>? {
        if (stem.length < 4) return null
        val stemLower = stem.lowercase(Locale.ROOT)
        val results = LinkedHashMap<String, Int>()
        return try {
            db.rawQuery(
                "SELECT word, translation FROM dict WHERE LOWER(translation) LIKE ? LIMIT 40",
                arrayOf("%$stemLower%")
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val enWord = cursor.getString(0)?.trim().orEmpty()
                    val ruTrans = cursor.getString(1)?.trim().orEmpty()
                    if (enWord.isEmpty() || ruTrans.isEmpty()) continue
                    if (!enWord.any { isLatinChar(it) }) continue
                    val tokens = CYRILLIC_WORD_REGEX.findAll(ruTrans.lowercase(Locale.ROOT)).map { it.value }.toList()
                    val matchToken = tokens.firstOrNull { it.startsWith(stemLower) && it.length <= stemLower.length + 5 }
                    if (matchToken != null) {
                        val score = 30 - (matchToken.length - stemLower.length).coerceAtLeast(0) * 3 - (ruTrans.length / 18)
                        val existing = results[enWord]
                        if (existing == null || score > existing) {
                            results[enWord] = score
                        }
                    }
                }
            }
            if (results.isNotEmpty()) {
                val top = results.entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.length })
                    .take(4)
                    .map { it.key }
                stem to top.joinToString(", ")
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun scoreRussianReverseMatch(
        candidate: String,
        candidateNoYo: String,
        enWord: String,
        rawTranslation: String
    ): Int {
        val cleaned = rawTranslation.replace(PAREN_NOTE_REGEX, " ").lowercase(Locale.ROOT).trim()
        val cleanedNoYo = cleaned.replace('ё', 'е')
        val parts = cleaned.split(SPLIT_TRANSLATION_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
        val tokens = CYRILLIC_WORD_REGEX.findAll(cleaned).map { it.value }.toList()
        val tokensNoYo = tokens.map { it.replace('ё', 'е') }

        var score = 0
        when {
            cleaned == candidate || cleanedNoYo == candidateNoYo -> score += 120
            parts.any { it == candidate || it.replace('ё', 'е') == candidateNoYo } -> score += 80
            tokens.contains(candidate) || tokensNoYo.contains(candidateNoYo) -> score += 35
            else -> return 0
        }

        // Prefer single English words and concise dictionary entries
        if (!enWord.contains(' ')) score += 12
        score -= (rawTranslation.length / 20).coerceAtMost(20)
        return score.coerceAtLeast(1)
    }

    private fun queryDbExact(db: SQLiteDatabase?, word: String): String? {
        if (db == null || word.isBlank()) return null
        return try {
            db.rawQuery(
                "SELECT translation FROM dict WHERE LOWER(word) = ? LIMIT 1",
                arrayOf(word.lowercase(Locale.ROOT))
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDbPrefix(db: SQLiteDatabase, stem: String): Pair<String, String>? {
        return try {
            db.rawQuery(
                "SELECT word, translation FROM dict WHERE LOWER(word) LIKE ? ORDER BY LENGTH(word) ASC LIMIT 1",
                arrayOf("${stem.lowercase(Locale.ROOT)}%")
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val w = cursor.getString(0).orEmpty()
                    val t = cursor.getString(1).orEmpty()
                    if (t.isNotBlank()) w to t else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadDictionary(context: Context, onProgress: (Int, String) -> Unit = { _, _ -> }): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                onProgress(10, "Инициализация словаря... 10%")
                val file = getDictionaryFile(context)
                if (file.exists()) {
                    file.delete()
                }
                onProgress(30, "Создание локальной базы... 30%")
                createSeededSqliteDictionary(file)
                onProgress(70, "База данных готова (70%)")

                // Try downloading full dictionary from network in background with percentage/time
                try {
                    var currentUrl = DICT_URL
                    var redirectCount = 0
                    while (redirectCount < 5) {
                        val url = URL(currentUrl)
                        val conn = url.openConnection() as HttpURLConnection
                        conn.instanceFollowRedirects = false
                        conn.connectTimeout = 5000
                        conn.readTimeout = 5000
                        conn.connect()
                        val responseCode = conn.responseCode
                        if (responseCode == 301 || responseCode == 302 || responseCode == 307 || responseCode == 308) {
                            val newUrl = conn.getHeaderField("Location")
                            conn.disconnect()
                            if (newUrl != null) {
                                currentUrl = newUrl
                                redirectCount++
                                continue
                            } else {
                                break
                            }
                        } else if (responseCode == HttpURLConnection.HTTP_OK) {
                            val fileLength = conn.contentLength
                            val tempFile = File(context.filesDir, "dict_temp.sqlite")
                            val inputStream = conn.inputStream
                            val outputStream = FileOutputStream(tempFile)
                            val data = ByteArray(8192)
                            var total: Long = 0
                            var count: Int
                            val startTime = System.currentTimeMillis()

                            while (inputStream.read(data).also { count = it } != -1) {
                                total += count.toLong()
                                outputStream.write(data, 0, count)
                                if (fileLength > 0) {
                                    val progress = 70 + ((total * 25) / fileLength).toInt().coerceIn(0, 25)
                                    val elapsedSec = (System.currentTimeMillis() - startTime) / 1000L
                                    val speed = if (elapsedSec > 0) total / elapsedSec else total
                                    val remainingBytes = fileLength - total
                                    val remainingSec = if (speed > 0) remainingBytes / speed else 0
                                    onProgress(progress, "Скачивание: $progress% (осталось ${remainingSec}с)")
                                }
                            }
                            outputStream.flush()
                            outputStream.close()
                            inputStream.close()
                            conn.disconnect()
                            if (tempFile.exists() && tempFile.length() > 0 && isSqliteReadable(tempFile)) {
                                if (file.exists()) file.delete()
                                tempFile.renameTo(file)
                            } else if (tempFile.exists()) {
                                tempFile.delete()
                            }
                            break
                        } else {
                            conn.disconnect()
                            break
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Network dictionary download skipped/failed, using local fallback", e)
                }

                onProgress(100, "Словарь успешно обновлён (100%)")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error creating dictionary", e)
                false
            }
        }
    }
}
