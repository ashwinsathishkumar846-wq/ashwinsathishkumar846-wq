package com.dualcam.speech

/** An offline model from https://alphacephei.com/vosk/models, with the size and MD5 published there. */
data class SpeechModel(val language: String, val label: String, val name: String, val bytes: Long, val md5: String) {
    val url: String get() = "https://alphacephei.com/vosk/models/$name.zip"
    val megabytes: Int get() = (bytes / 1_000_000).toInt()
}

object ModelCatalog {
    val models: List<SpeechModel> = listOf(
        SpeechModel("en-US", "English (US)", "vosk-model-small-en-us-0.15", 41205931, "09ab50ccd62b674cbaa231b825f9c1cb"),
        SpeechModel("en-IN", "English (India)", "vosk-model-small-en-in-0.4", 37573330, "62fd085f33c8c5fc01a235030e2a1fe3"),
        SpeechModel("en-GB", "English (UK)", "vosk-model-small-en-gb-0.15", 42757500, "6afd611b04b2b47c129c3615dc502383"),
        SpeechModel("hi", "Hindi", "vosk-model-small-hi-0.22", 44458845, "80f1265262c9a8a515f2707498e1b485"),
        SpeechModel("te", "Telugu", "vosk-model-small-te-0.42", 60544249, "ae3c093fd7dd883d462983b15900ca61"),
        SpeechModel("gu", "Gujarati", "vosk-model-small-gu-0.42", 108054987, "4595a6f0cc0c88fee6eec7d80496fc10"),
        SpeechModel("ar", "Arabic", "vosk-model-small-ar-0.3", 104351896, "0eb578c0779f85ef039b7ee5bc1b64ed"),
        SpeechModel("ca", "Catalan", "vosk-model-small-ca-0.4", 43405881, "5dc7901815fef3dc8b784b31f309385c"),
        SpeechModel("cs", "Czech", "vosk-model-small-cs-0.4-rhasspy", 46088666, "df5ddac5ee8632f6b46a6fc751953286"),
        SpeechModel("zh", "Chinese", "vosk-model-small-cn-0.22", 43898754, "d1a8e82933dcc7632667c036b0bb3dbb"),
        SpeechModel("de", "German", "vosk-model-small-de-0.15", 46499967, "4f21f92c0897b48287ef8839420608eb"),
        SpeechModel("es", "Spanish", "vosk-model-small-es-0.42", 39817833, "2d5c94f9859a84881a0ef744738ebd31"),
        SpeechModel("fa", "Farsi", "vosk-model-small-fa-0.42", 53431220, "cc2b18af256ffab2c44055f6a02ecb3d"),
        SpeechModel("fr", "French", "vosk-model-small-fr-0.22", 42233323, "8873b1234503f6edd55f54bfff31cf3e"),
        SpeechModel("it", "Italian", "vosk-model-small-it-0.22", 49665141, "fbd8f9c72cbb8c3dfa3e4581bd3585f4"),
        SpeechModel("ja", "Japanese", "vosk-model-small-ja-0.22", 49704573, "0e3163dd62dfb0d823353718ac3cbf79"),
        SpeechModel("ka", "Georgian", "vosk-model-small-ka-0.42", 45682310, "7e95b6a69b60a5f1c45e29d1cd2ac353"),
        SpeechModel("kk", "Kazakh", "vosk-model-small-kz-0.42", 59697294, "1c7dc487ac5e0c24acfa7566c106ba2d"),
        SpeechModel("ko", "Korean", "vosk-model-small-ko-0.22", 86914329, "fa8029a173787a159e0e72fe6135f890"),
        SpeechModel("nl", "Dutch", "vosk-model-small-nl-0.22", 40441176, "4582e1f20d6849099da08511f9797017"),
        SpeechModel("pl", "Polish", "vosk-model-small-pl-0.22", 52979372, "91cbbd6231320467da672be31827b6ac"),
        SpeechModel("pt", "Portuguese", "vosk-model-small-pt-0.3", 32453112, "458c69371c5a0b9ab6ee8fa417bf89da"),
        SpeechModel("ru", "Russian", "vosk-model-small-ru-0.22", 46236750, "d1759dc83eb8fd87850129afbd9f4b7b"),
        SpeechModel("tr", "Turkish", "vosk-model-small-tr-0.3", 36855784, "198511631860597639a0ebf779263fcf"),
        SpeechModel("uk", "Ukrainian", "vosk-model-small-uk-v3-nano", 77622640, "d702875ec80a3cdf7b313008939c8116"),
        SpeechModel("uz", "Uzbek", "vosk-model-small-uz-0.22", 51061189, "4d75acfef76fe919c8fb68cd1179c182"),
        SpeechModel("vi", "Vietnamese", "vosk-model-small-vn-0.4", 33656337, "b31b474a1ef75488c5fa575f8e2a1269"),
    )

    /** Exact tag first, then any model of the same language. */
    fun forLanguage(tag: String): SpeechModel? =
        models.firstOrNull { it.language.equals(tag, ignoreCase = true) }
            ?: variants(tag).firstOrNull()

    /** All models of a language, whatever the country. */
    fun variants(tag: String): List<SpeechModel> = models.filter { it.language.substringBefore('-').equals(tag.substringBefore('-'), ignoreCase = true) }

    fun label(tag: String): String = forLanguage(tag)?.label ?: tag
}
