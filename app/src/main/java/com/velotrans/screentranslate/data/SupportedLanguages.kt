package com.velotrans.screentranslate.data

import com.google.mlkit.nl.translate.TranslateLanguage
import java.text.Normalizer
import java.util.Locale

data class LanguageOption(
    val code: String,
    val displayName: String,
    val shortCode: String,
    val nativeName: String,
    val mlKitCode: String? = null,
    val isPopular: Boolean = false
) {
    val supportsOffline: Boolean
        get() = mlKitCode != null

    /** Precomputed ASCII-folded search string for instant Vietnamese/English/code filtering */
    val searchKey: String by lazy {
        foldForSearch("$displayName $nativeName $code $shortCode")
    }

    companion object {
        fun foldForSearch(input: String): String {
            val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
            val stripped = Regex("\\p{InCombiningDiacriticalMarks}+").replace(decomposed, "")
            return stripped
                .replace('đ', 'd')
                .replace('Đ', 'd')
                .lowercase(Locale.ROOT)
        }
    }
}

/**
 * Full Google Translate–equivalent language catalog (135+ languages):
 * - 59 languages run 100% offline via ML Kit On-Device Neural Translation (zero network latency).
 * - All 135+ languages (including Khmer, Lao, Myanmar, Traditional Chinese, Cantonese, Mongolian,
 *   Kazakh, Serbian, Nepali, Sinhala, Hmong, Latin, etc.) are seamlessly supported via our
 *   batched hybrid online translator with instant RAM caching.
 */
object SupportedLanguages {
    const val AUTO_CODE = "auto"

    val AUTO = LanguageOption(
        code = AUTO_CODE,
        displayName = "Tự động",
        shortCode = "AUTO",
        nativeName = "Tự động nhận biết · Auto-detect",
        mlKitCode = null,
        isPopular = true
    )

    val TARGET_LANGUAGES: List<LanguageOption> = listOf(
        // === Popular / Featured first ===
        LanguageOption("vi", "Tiếng Việt", "VI", "Tiếng Việt · Vietnamese", TranslateLanguage.VIETNAMESE, isPopular = true),
        LanguageOption("en", "Tiếng Anh", "EN", "English", TranslateLanguage.ENGLISH, isPopular = true),
        LanguageOption("zh", "Tiếng Trung (Giản thể)", "ZH", "中文 (简体) · Chinese Simplified", TranslateLanguage.CHINESE, isPopular = true),
        LanguageOption("zh-TW", "Tiếng Trung (Phồn thể)", "ZH-TW", "中文 (繁體) · Chinese Traditional", null, isPopular = true),
        LanguageOption("ja", "Tiếng Nhật", "JA", "日本語 · Japanese", TranslateLanguage.JAPANESE, isPopular = true),
        LanguageOption("ko", "Tiếng Hàn", "KO", "한국어 · Korean", TranslateLanguage.KOREAN, isPopular = true),
        LanguageOption("fr", "Tiếng Pháp", "FR", "Français · French", TranslateLanguage.FRENCH, isPopular = true),
        LanguageOption("de", "Tiếng Đức", "DE", "Deutsch · German", TranslateLanguage.GERMAN, isPopular = true),
        LanguageOption("es", "Tiếng Tây Ban Nha", "ES", "Español · Spanish", TranslateLanguage.SPANISH, isPopular = true),
        LanguageOption("ru", "Tiếng Nga", "RU", "Русский · Russian", TranslateLanguage.RUSSIAN, isPopular = true),
        LanguageOption("th", "Tiếng Thái", "TH", "ไทย · Thai", TranslateLanguage.THAI, isPopular = true),
        LanguageOption("id", "Tiếng Indonesia", "ID", "Bahasa Indonesia", TranslateLanguage.INDONESIAN, isPopular = true),
        LanguageOption("km", "Tiếng Khmer (Campuchia)", "KM", "ភាសាខ្មែរ · Khmer", null, isPopular = true),
        LanguageOption("lo", "Tiếng Lào", "LO", "ພາສາລາວ · Lao", null, isPopular = true),
        LanguageOption("my", "Tiếng Myanmar (Miến Điện)", "MY", "မြန်မာ · Burmese", null, isPopular = true),
        LanguageOption("pt", "Tiếng Bồ Đào Nha", "PT", "Português · Portuguese", TranslateLanguage.PORTUGUESE, isPopular = true),
        LanguageOption("it", "Tiếng Ý", "IT", "Italiano · Italian", TranslateLanguage.ITALIAN, isPopular = true),
        LanguageOption("ar", "Tiếng Ả Rập", "AR", "العربية · Arabic", TranslateLanguage.ARABIC, isPopular = true),
        LanguageOption("hi", "Tiếng Hindi", "HI", "हिन्दी · Hindi", TranslateLanguage.HINDI, isPopular = true),
        LanguageOption("ms", "Tiếng Mã Lai", "MS", "Bahasa Melayu · Malay", TranslateLanguage.MALAY, isPopular = true),
        LanguageOption("tl", "Tiếng Philippines (Tagalog)", "TL", "Filipino · Tagalog", TranslateLanguage.TAGALOG, isPopular = true),
        LanguageOption("yue", "Tiếng Quảng Đông", "YUE", "粵語 · Cantonese", null, isPopular = true),

        // === Full Google Translate A-Z Catalog (All remaining ML Kit 59 + Extended 135+) ===
        LanguageOption("af", "Tiếng Afrikaans", "AF", "Afrikaans", TranslateLanguage.AFRIKAANS),
        LanguageOption("sq", "Tiếng Albania", "SQ", "Shqip · Albanian", TranslateLanguage.ALBANIAN),
        LanguageOption("am", "Tiếng Amharic", "AM", "አማርኛ · Amharic"),
        LanguageOption("hy", "Tiếng Armenia", "HY", "Հայերեն · Armenian"),
        LanguageOption("as", "Tiếng Assam", "AS", "অসমীয়া · Assamese"),
        LanguageOption("ay", "Tiếng Aymara", "AY", "Aymar aru · Aymara"),
        LanguageOption("az", "Tiếng Azerbaijan", "AZ", "Azərbaycan · Azerbaijani"),
        LanguageOption("bm", "Tiếng Bambara", "BM", "Bamanankan · Bambara"),
        LanguageOption("eu", "Tiếng Basque", "EU", "Euskara · Basque"),
        LanguageOption("be", "Tiếng Belarus", "BE", "Беларуская · Belarusian", TranslateLanguage.BELARUSIAN),
        LanguageOption("bn", "Tiếng Bengal", "BN", "বাংলা · Bengali", TranslateLanguage.BENGALI),
        LanguageOption("bho", "Tiếng Bhojpuri", "BHO", "भोजपुरी · Bhojpuri"),
        LanguageOption("bs", "Tiếng Bosnia", "BS", "Bosanski · Bosnian"),
        LanguageOption("bg", "Tiếng Bulgaria", "BG", "Български · Bulgarian", TranslateLanguage.BULGARIAN),
        LanguageOption("ca", "Tiếng Catalan", "CA", "Català · Catalan", TranslateLanguage.CATALAN),
        LanguageOption("ceb", "Tiếng Cebuano", "CEB", "Binisaya · Cebuano"),
        LanguageOption("ny", "Tiếng Chichewa", "NY", "Chichewa · Nyanja"),
        LanguageOption("co", "Tiếng Corsica", "CO", "Corsu · Corsican"),
        LanguageOption("hr", "Tiếng Croatia", "HR", "Hrvatski · Croatian", TranslateLanguage.CROATIAN),
        LanguageOption("cs", "Tiếng Séc", "CS", "Čeština · Czech", TranslateLanguage.CZECH),
        LanguageOption("da", "Tiếng Đan Mạch", "DA", "Dansk · Danish", TranslateLanguage.DANISH),
        LanguageOption("dv", "Tiếng Dhivehi", "DV", "ދިވެހި · Dhivehi"),
        LanguageOption("doi", "Tiếng Dogri", "DOI", "डोगरी · Dogri"),
        LanguageOption("nl", "Tiếng Hà Lan", "NL", "Nederlands · Dutch", TranslateLanguage.DUTCH),
        LanguageOption("eo", "Tiếng Quốc tế ngữ (Esperanto)", "EO", "Esperanto", TranslateLanguage.ESPERANTO),
        LanguageOption("et", "Tiếng Estonia", "ET", "Eesti · Estonian", TranslateLanguage.ESTONIAN),
        LanguageOption("ee", "Tiếng Ewe", "EE", "Eʋegbe · Ewe"),
        LanguageOption("fi", "Tiếng Phần Lan", "FI", "Suomi · Finnish", TranslateLanguage.FINNISH),
        LanguageOption("fy", "Tiếng Frisia", "FY", "Frysk · Frisian"),
        LanguageOption("gl", "Tiếng Galicia", "GL", "Galego · Galician", TranslateLanguage.GALICIAN),
        LanguageOption("ka", "Tiếng Gruzia (Georgia)", "KA", "ქართული · Georgian", TranslateLanguage.GEORGIAN),
        LanguageOption("el", "Tiếng Hy Lạp", "EL", "Ελληνικά · Greek", TranslateLanguage.GREEK),
        LanguageOption("gn", "Tiếng Guarani", "GN", "Avañe'ẽ · Guarani"),
        LanguageOption("gu", "Tiếng Gujarati", "GU", "ગુજરાતી · Gujarati", TranslateLanguage.GUJARATI),
        LanguageOption("ht", "Tiếng Creole Haiti", "HT", "Kreyòl ayisyen · Haitian Creole", TranslateLanguage.HAITIAN_CREOLE),
        LanguageOption("ha", "Tiếng Hausa", "HA", "Hausa"),
        LanguageOption("haw", "Tiếng Hawaii", "HAW", "ʻŌlelo Hawaiʻi · Hawaiian"),
        LanguageOption("he", "Tiếng Do Thái (Hebrew)", "HE", "עברית · Hebrew", TranslateLanguage.HEBREW),
        LanguageOption("hmn", "Tiếng H'Mông", "HMN", "Hmoob · Hmong"),
        LanguageOption("hu", "Tiếng Hungary", "HU", "Magyar · Hungarian", TranslateLanguage.HUNGARIAN),
        LanguageOption("is", "Tiếng Iceland", "IS", "Íslenska · Icelandic", TranslateLanguage.ICELANDIC),
        LanguageOption("ig", "Tiếng Igbo", "IG", "Asụsụ Igbo · Igbo"),
        LanguageOption("ilo", "Tiếng Ilocano", "ILO", "Ilokano · Ilocano"),
        LanguageOption("ga", "Tiếng Ireland", "GA", "Gaeilge · Irish", TranslateLanguage.IRISH),
        LanguageOption("jw", "Tiếng Java", "JW", "Basa Jawa · Javanese"),
        LanguageOption("kn", "Tiếng Kannada", "KN", "ಕನ್ನಡ · Kannada", TranslateLanguage.KANNADA),
        LanguageOption("kk", "Tiếng Kazakhstan", "KK", "Қазақ тілі · Kazakh"),
        LanguageOption("rw", "Tiếng Kinyarwanda", "RW", "Ikinyarwanda · Kinyarwanda"),
        LanguageOption("gom", "Tiếng Konkani", "GOM", "कोंकणी · Konkani"),
        LanguageOption("kri", "Tiếng Krio", "KRI", "Krio"),
        LanguageOption("ku", "Tiếng Kurd (Kurmanji)", "KU", "Kurdî · Kurdish"),
        LanguageOption("ckb", "Tiếng Kurd (Sorani)", "CKB", "کوردیی ناوەندی · Kurdish Sorani"),
        LanguageOption("ky", "Tiếng Kyrgyz", "KY", "Кыргызча · Kyrgyz"),
        LanguageOption("la", "Tiếng Latinh", "LA", "Latina · Latin"),
        LanguageOption("lv", "Tiếng Latvia", "LV", "Latviešu · Latvian", TranslateLanguage.LATVIAN),
        LanguageOption("ln", "Tiếng Lingala", "LN", "Lingála · Lingala"),
        LanguageOption("lt", "Tiếng Litva", "LT", "Lietuvių · Lithuanian", TranslateLanguage.LITHUANIAN),
        LanguageOption("lg", "Tiếng Luganda", "LG", "Luganda"),
        LanguageOption("lb", "Tiếng Luxembourg", "LB", "Lëtzebuergesch · Luxembourgish"),
        LanguageOption("mk", "Tiếng Macedonia", "MK", "Македонски · Macedonian", TranslateLanguage.MACEDONIAN),
        LanguageOption("mai", "Tiếng Maithili", "MAI", "मैथिली · Maithili"),
        LanguageOption("mg", "Tiếng Malagasy", "MG", "Malagasy"),
        LanguageOption("ml", "Tiếng Malayalam", "ML", "മലയാളം · Malayalam"),
        LanguageOption("mt", "Tiếng Malta", "MT", "Malti · Maltese", TranslateLanguage.MALTESE),
        LanguageOption("mi", "Tiếng Maori", "MI", "Te Reo Māori · Maori"),
        LanguageOption("mr", "Tiếng Marathi", "MR", "मराठी · Marathi", TranslateLanguage.MARATHI),
        LanguageOption("mni-Mtei", "Tiếng Meiteilon (Manipuri)", "MNI", "ꯃꯩꯇꯩꯂꯣꯟ · Manipuri"),
        LanguageOption("lus", "Tiếng Mizo", "LUS", "Mizo ṭawng · Mizo"),
        LanguageOption("mn", "Tiếng Mông Cổ", "MN", "Монгол · Mongolian"),
        LanguageOption("ne", "Tiếng Nepal", "NE", "नेपाली · Nepali"),
        LanguageOption("no", "Tiếng Na Uy", "NO", "Norsk · Norwegian", TranslateLanguage.NORWEGIAN),
        LanguageOption("or", "Tiếng Odia (Oriya)", "OR", "ଓଡ଼ିଆ · Odia"),
        LanguageOption("om", "Tiếng Oromo", "OM", "Afaan Oromoo · Oromo"),
        LanguageOption("ps", "Tiếng Pashto", "PS", "پښتو · Pashto"),
        LanguageOption("fa", "Tiếng Ba Tư (Persian)", "FA", "فارسی · Persian", TranslateLanguage.PERSIAN),
        LanguageOption("pl", "Tiếng Ba Lan", "PL", "Polski · Polish", TranslateLanguage.POLISH),
        LanguageOption("pa", "Tiếng Punjab", "PA", "ਪੰਜਾਬੀ · Punjabi"),
        LanguageOption("qu", "Tiếng Quechua", "QU", "Runasimi · Quechua"),
        LanguageOption("ro", "Tiếng Romania", "RO", "Română · Romanian", TranslateLanguage.ROMANIAN),
        LanguageOption("sm", "Tiếng Samoa", "SM", "Gagana Sāmoa · Samoan"),
        LanguageOption("sa", "Tiếng Phạn (Sanskrit)", "SA", "संस्कृतम् · Sanskrit"),
        LanguageOption("gd", "Tiếng Gael Scotland", "GD", "Gàidhlig · Scots Gaelic"),
        LanguageOption("nso", "Tiếng Sepedi", "NSO", "Sepedi · Northern Sotho"),
        LanguageOption("sr", "Tiếng Serbia", "SR", "Српски · Serbian"),
        LanguageOption("st", "Tiếng Sesotho", "ST", "Sesotho"),
        LanguageOption("sn", "Tiếng Shona", "SN", "chiShona · Shona"),
        LanguageOption("sd", "Tiếng Sindhi", "SD", "سنڌي · Sindhi"),
        LanguageOption("si", "Tiếng Sinhala", "SI", "සිංහල · Sinhala"),
        LanguageOption("sk", "Tiếng Slovakia", "SK", "Slovenčina · Slovak", TranslateLanguage.SLOVAK),
        LanguageOption("sl", "Tiếng Slovenia", "SL", "Slovenščina · Slovenian", TranslateLanguage.SLOVENIAN),
        LanguageOption("so", "Tiếng Somali", "SO", "Soomaali · Somali"),
        LanguageOption("su", "Tiếng Sunda", "SU", "Basa Sunda · Sundanese"),
        LanguageOption("sw", "Tiếng Swahili", "SW", "Kiswahili · Swahili", TranslateLanguage.SWAHILI),
        LanguageOption("sv", "Tiếng Thụy Điển", "SV", "Svenska · Swedish", TranslateLanguage.SWEDISH),
        LanguageOption("tg", "Tiếng Tajik", "TG", "Тоҷикӣ · Tajik"),
        LanguageOption("ta", "Tiếng Tamil", "TA", "தமிழ் · Tamil", TranslateLanguage.TAMIL),
        LanguageOption("tt", "Tiếng Tatar", "TT", "Татарча · Tatar"),
        LanguageOption("te", "Tiếng Telugu", "TE", "తెలుగు · Telugu", TranslateLanguage.TELUGU),
        LanguageOption("bo", "Tiếng Tây Tạng", "BO", "བོད་སྐད · Tibetan"),
        LanguageOption("ti", "Tiếng Tigrinya", "TI", "ትግርኛ · Tigrinya"),
        LanguageOption("ts", "Tiếng Tsonga", "TS", "Xitsonga · Tsonga"),
        LanguageOption("tr", "Tiếng Thổ Nhĩ Kỳ", "TR", "Türkçe · Turkish", TranslateLanguage.TURKISH),
        LanguageOption("tk", "Tiếng Turkmen", "TK", "Türkmençe · Turkmen"),
        LanguageOption("ak", "Tiếng Twi (Akan)", "AK", "Twi · Akan"),
        LanguageOption("uk", "Tiếng Ukraina", "UK", "Українська · Ukrainian", TranslateLanguage.UKRAINIAN),
        LanguageOption("ur", "Tiếng Urdu", "UR", "اردو · Urdu", TranslateLanguage.URDU),
        LanguageOption("ug", "Tiếng Duy Ngô Nhĩ (Uyghur)", "UG", "ئۇيغۇرچە · Uyghur"),
        LanguageOption("uz", "Tiếng Uzbekistan", "UZ", "Oʻzbekcha · Uzbek"),
        LanguageOption("cy", "Tiếng Wales", "CY", "Cymraeg · Welsh", TranslateLanguage.WELSH),
        LanguageOption("xh", "Tiếng Xhosa", "XH", "isiXhosa · Xhosa"),
        LanguageOption("yi", "Tiếng Yiddish", "YI", "ייִדיש · Yiddish"),
        LanguageOption("yo", "Tiếng Yoruba", "YO", "Èdè Yorùbá · Yoruba"),
        LanguageOption("zu", "Tiếng Zulu", "ZU", "isiZulu · Zulu"),

        // === Full Google Translate 2024–2026 Expansion Catalog (240+ languages total) ===
        LanguageOption("ab", "Tiếng Abkhaz", "AB", "Аԥсуа · Abkhaz"),
        LanguageOption("ace", "Tiếng Aceh", "ACE", "Acèh · Acehnese"),
        LanguageOption("ach", "Tiếng Acholi", "ACH", "Acholi"),
        LanguageOption("aa", "Tiếng Afar", "AA", "Qafar af · Afar"),
        LanguageOption("alz", "Tiếng Alur", "ALZ", "Alur"),
        LanguageOption("av", "Tiếng Avar", "AV", "Авар · Avar"),
        LanguageOption("awa", "Tiếng Awadhi", "AWA", "अवधी · Awadhi"),
        LanguageOption("ban", "Tiếng Bali", "BAN", "Basa Bali · Balinese"),
        LanguageOption("bal", "Tiếng Baluchi", "BAL", "بلوچی · Baluchi"),
        LanguageOption("bci", "Tiếng Baoule", "BCI", "Baoulé"),
        LanguageOption("ba", "Tiếng Bashkir", "BA", "Башҡортса · Bashkir"),
        LanguageOption("btx", "Tiếng Batak Karo", "BTX", "Batak Karo"),
        LanguageOption("bts", "Tiếng Batak Simalungun", "BTS", "Batak Simalungun"),
        LanguageOption("bbc", "Tiếng Batak Toba", "BBC", "Batak Toba"),
        LanguageOption("bem", "Tiếng Bemba", "BEM", "Chibemba · Bemba"),
        LanguageOption("bew", "Tiếng Betawi", "BEW", "Betawi"),
        LanguageOption("bik", "Tiếng Bikol", "BIK", "Bikol"),
        LanguageOption("br", "Tiếng Breton", "BR", "Brezhoneg · Breton"),
        LanguageOption("bua", "Tiếng Buryat", "BUA", "Буряад · Buryat"),
        LanguageOption("ch", "Tiếng Chamorro", "CH", "Finu' Chamoru · Chamorro"),
        LanguageOption("ce", "Tiếng Chechen", "CE", "Нохчийн · Chechen"),
        LanguageOption("chk", "Tiếng Chuuk", "CHK", "Chuukese"),
        LanguageOption("cv", "Tiếng Chuvash", "CV", "Чӑвашла · Chuvash"),
        LanguageOption("crh", "Tiếng Tatar Krym", "CRH", "Qırımtatarca · Crimean Tatar"),
        LanguageOption("prs", "Tiếng Dari", "PRS", "دری · Dari"),
        LanguageOption("din", "Tiếng Dinka", "DIN", "Thuɔŋjäŋ · Dinka"),
        LanguageOption("dom", "Tiếng Dombe", "DOM", "Dombe"),
        LanguageOption("dyu", "Tiếng Dyula", "DYU", "Julakan · Dyula"),
        LanguageOption("dz", "Tiếng Dzongkha (Bhutan)", "DZ", "རྫོང་ཁ · Dzongkha"),
        LanguageOption("fo", "Tiếng Faroe", "FO", "Føroyskt · Faroese"),
        LanguageOption("fj", "Tiếng Fiji", "FJ", "Vosa Vakaviti · Fijian"),
        LanguageOption("fon", "Tiếng Fon", "FON", "Fɔngbè · Fon"),
        LanguageOption("fur", "Tiếng Friuli", "FUR", "Furlan · Friulian"),
        LanguageOption("ff", "Tiếng Fulani", "FF", "Fulfulde · Fulani"),
        LanguageOption("gaa", "Tiếng Ga", "GAA", "Gã · Ga"),
        LanguageOption("cnh", "Tiếng Hakha Chin", "CNH", "Laiholh · Hakha Chin"),
        LanguageOption("hil", "Tiếng Hiligaynon", "HIL", "Ilonggo · Hiligaynon"),
        LanguageOption("hrx", "Tiếng Hunsrik", "HRX", "Hunsrik"),
        LanguageOption("iba", "Tiếng Iban", "IBA", "Jaku Iban · Iban"),
        LanguageOption("jam", "Tiếng Patois Jamaica", "JAM", "Jamaican Patois"),
        LanguageOption("kac", "Tiếng Jingpo (Kachin)", "KAC", "Jingpho · Kachin"),
        LanguageOption("kl", "Tiếng Greenland (Kalaallisut)", "KL", "Kalaallisut"),
        LanguageOption("kr", "Tiếng Kanuri", "KR", "Kanuri"),
        LanguageOption("pam", "Tiếng Kapampangan", "PAM", "Kapampangan"),
        LanguageOption("kha", "Tiếng Khasi", "KHA", "Khasi"),
        LanguageOption("cgg", "Tiếng Kiga", "CGG", "Rukiga · Kiga"),
        LanguageOption("kg", "Tiếng Kongo (Kikongo)", "KG", "Kikongo"),
        LanguageOption("ktu", "Tiếng Kituba", "KTU", "Kituba"),
        LanguageOption("trp", "Tiếng Kokborok", "TRP", "Kokborok"),
        LanguageOption("kv", "Tiếng Komi", "KV", "Коми · Komi"),
        LanguageOption("ltg", "Tiếng Latgalia", "LTG", "Latgalīšu · Latgalian"),
        LanguageOption("lij", "Tiếng Liguria", "LIJ", "Ligure · Ligurian"),
        LanguageOption("li", "Tiếng Limburg", "LI", "Limburgs · Limburgish"),
        LanguageOption("lmo", "Tiếng Lombard", "LMO", "Lombard"),
        LanguageOption("luo", "Tiếng Luo", "LUO", "Dholuo · Luo"),
        LanguageOption("mad", "Tiếng Madura", "MAD", "Basa Madura · Madurese"),
        LanguageOption("mak", "Tiếng Makassar", "MAK", "Basa Mangkasara · Makassarese"),
        LanguageOption("ms-Arab", "Tiếng Mã Lai (Jawi)", "MS-J", "بهاس ملايو · Malay Jawi"),
        LanguageOption("mam", "Tiếng Mam", "MAM", "Qyol Mam · Mam"),
        LanguageOption("gv", "Tiếng Manx", "GV", "Gaelg · Manx"),
        LanguageOption("mh", "Tiếng Marshall", "MH", "Kajin M̧ajeļ · Marshallese"),
        LanguageOption("mwr", "Tiếng Marwadi", "MWR", "मारवाड़ी · Marwadi"),
        LanguageOption("mfe", "Tiếng Creole Mauritius", "MFE", "Kreol Morisien · Mauritian Creole"),
        LanguageOption("chm", "Tiếng Meadow Mari", "CHM", "Олык марий · Meadow Mari"),
        LanguageOption("min", "Tiếng Minangkabau", "MIN", "Baso Minang · Minang"),
        LanguageOption("nhe", "Tiếng Nahuatl", "NHE", "Nahuatl"),
        LanguageOption("ndc-ZW", "Tiếng Ndau", "NDC", "Ndau"),
        LanguageOption("nr", "Tiếng Ndebele Nam", "NR", "isiNdebele · South Ndebele"),
        LanguageOption("new", "Tiếng Nepalbhasa (Newari)", "NEW", "नेपाल भाषा · Newari"),
        LanguageOption("nqo", "Tiếng NKo", "NQO", "ߒߞߏ · NKo"),
        LanguageOption("nus", "Tiếng Nuer", "NUS", "Thok Naath · Nuer"),
        LanguageOption("oc", "Tiếng Occitan", "OC", "Occitan"),
        LanguageOption("os", "Tiếng Ossetia", "OS", "Ирон · Ossetian"),
        LanguageOption("pag", "Tiếng Pangasinan", "PAG", "Pangasinan"),
        LanguageOption("pap", "Tiếng Papiamento", "PAP", "Papiamentu · Papiamento"),
        LanguageOption("pt-PT", "Tiếng Bồ Đào Nha (Bồ Đào Nha)", "PT-PT", "Português Europeu"),
        LanguageOption("pa-Arab", "Tiếng Punjab (Shahmukhi)", "PA-A", "شاہ مکھی · Punjabi Shahmukhi"),
        LanguageOption("kek", "Tiếng Q'eqchi'", "KEK", "Q'eqchi'"),
        LanguageOption("rom", "Tiếng Romani", "ROM", "Romani"),
        LanguageOption("rn", "Tiếng Rundi", "RN", "Ikirundi · Rundi"),
        LanguageOption("se", "Tiếng Sami Bắc", "SE", "Davvisámegiella · Northern Sami"),
        LanguageOption("sg", "Tiếng Sango", "SG", "Sängö · Sango"),
        LanguageOption("sat-Latn", "Tiếng Santali", "SAT", "Santali"),
        LanguageOption("crs", "Tiếng Creole Seychelles", "CRS", "Seselwa · Seychellois Creole"),
        LanguageOption("shn", "Tiếng Shan", "SHN", "လိၵ်ႈတႆး · Shan"),
        LanguageOption("scn", "Tiếng Sicilia", "SCN", "Sicilianu · Sicilian"),
        LanguageOption("szl", "Tiếng Silesia", "SZL", "Ślůnski · Silesian"),
        LanguageOption("sus", "Tiếng Susu", "SUS", "Sosoxui · Susu"),
        LanguageOption("ss", "Tiếng Swati", "SS", "siSwati · Swati"),
        LanguageOption("ty", "Tiếng Tahiti", "TY", "Reo Tahiti · Tahitian"),
        LanguageOption("ber-Latn", "Tiếng Tamazight", "BER", "Tamazight"),
        LanguageOption("tet", "Tiếng Tetum (Đông Timor)", "TET", "Tetun · Tetum"),
        LanguageOption("tiv", "Tiếng Tiv", "TIV", "Tiv"),
        LanguageOption("tpi", "Tiếng Tok Pisin", "TPI", "Tok Pisin"),
        LanguageOption("to", "Tiếng Tonga", "TO", "Lea fakatonga · Tongan"),
        LanguageOption("tn", "Tiếng Tswana", "TN", "Setswana · Tswana"),
        LanguageOption("tcy", "Tiếng Tulu", "TCY", "ತುಳು · Tulu"),
        LanguageOption("tum", "Tiếng Tumbuka", "TUM", "Chitumbuka · Tumbuka"),
        LanguageOption("tyv", "Tiếng Tuva", "TYV", "Тыва · Tuvan"),
        LanguageOption("udm", "Tiếng Udmurt", "UDM", "Удмурт · Udmurt"),
        LanguageOption("ve", "Tiếng Venda", "VE", "Tshivenḓa · Venda"),
        LanguageOption("vec", "Tiếng Veneto", "VEC", "Vèneto · Venetian"),
        LanguageOption("war", "Tiếng Waray", "WAR", "Winaray · Waray"),
        LanguageOption("wo", "Tiếng Wolof", "WO", "Wolof"),
        LanguageOption("sah", "Tiếng Yakut (Sakha)", "SAH", "Саха тыла · Yakut"),
        LanguageOption("yua", "Tiếng Maya Yucatec", "YUA", "Maaya T'aan · Yucatec Maya"),
        LanguageOption("zap", "Tiếng Zapotec", "ZAP", "Diidxazá · Zapotec")
    )

    val OFFLINE_LANGUAGES: List<LanguageOption> = TARGET_LANGUAGES.filter { it.supportsOffline }

    val SOURCE_LANGUAGES: List<LanguageOption> = listOf(AUTO) + TARGET_LANGUAGES

    private val byCode: Map<String, LanguageOption> = SOURCE_LANGUAGES.associateBy { it.code }
    private val byLowerCode: Map<String, LanguageOption> =
        SOURCE_LANGUAGES.associateBy { it.code.lowercase(Locale.ROOT) }

    fun findByCode(code: String?): LanguageOption {
        if (code.isNullOrBlank()) return AUTO
        val normalized = normalizeCode(code)
        return byCode[normalized] ?: byLowerCode[normalized.lowercase(Locale.ROOT)] ?: AUTO
    }

    fun findTargetByCode(code: String?): LanguageOption {
        if (code.isNullOrBlank()) return findByCode(detectDeviceLanguageCode())
        val normalized = normalizeCode(code)
        return (byCode[normalized] ?: byLowerCode[normalized.lowercase(Locale.ROOT)])
            ?.takeIf { it.code != AUTO_CODE }
            ?: TARGET_LANGUAGES.first()
    }

    /**
     * Resolves the Android device's active locale to our catalog code.
     * Used ONCE on first install to initialize default output language.
     */
    fun detectDeviceLanguageCode(locale: Locale = Locale.getDefault()): String {
        val lang = locale.language.lowercase(Locale.ROOT)
        val country = locale.country.uppercase(Locale.ROOT)
        val script = locale.script.uppercase(Locale.ROOT)

        val candidate = when {
            lang == "zh" && (country in setOf("TW", "HK", "MO") || script == "HANT") -> "zh-TW"
            lang == "zh" -> "zh"
            lang == "in" -> "id"
            lang == "iw" -> "he"
            lang == "ji" -> "yi"
            lang == "jv" -> "jw"
            lang == "fil" -> "tl"
            lang == "nb" || lang == "nn" -> "no"
            else -> lang
        }
        return if (isSupportedLanguageCode(candidate)) candidate else "en"
    }

    fun normalizeCode(raw: String): String {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        return when (lower) {
            "zh-cn", "zh-hans", "zh-sg" -> "zh"
            "zh-tw", "zh-hant", "zh-hk", "zh-mo" -> "zh-TW"
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            "jv" -> "jw"
            "fil" -> "tl"
            "nb", "nn" -> "no"
            "mni-mtei" -> "mni-Mtei"
            "gn-bo" -> "gn-BO"
            else -> byLowerCode[lower]?.code ?: trimmed
        }
    }

    fun isSupportedLanguageCode(code: String?): Boolean {
        if (code.isNullOrBlank() || code == AUTO_CODE) return false
        val normalized = normalizeCode(code)
        return byCode.containsKey(normalized) || byLowerCode.containsKey(normalized.lowercase(Locale.ROOT))
    }

    fun getMlKitCode(code: String?): String? {
        if (code.isNullOrBlank() || code == AUTO_CODE) return null
        val opt = findByCode(code)
        return opt.mlKitCode
    }

    fun isOfflinePairSupported(sourceCode: String?, targetCode: String?): Boolean {
        return getMlKitCode(sourceCode) != null && getMlKitCode(targetCode) != null
    }

    /** Maps our catalog code to the Google Translate API parameter (`zh-CN` for simplified Chinese, etc.). */
    fun toGoogleTranslateParam(code: String): String {
        val normalized = normalizeCode(code)
        return when (normalized) {
            AUTO_CODE -> "auto"
            "zh" -> "zh-CN"
            else -> normalized
        }
    }

    fun filterLanguages(
        options: List<LanguageOption>,
        query: String,
        onlyOffline: Boolean = false
    ): List<LanguageOption> {
        val trimmed = query.trim()
        val foldedQuery = LanguageOption.foldForSearch(trimmed)
        return options.filter { opt ->
            val matchesOffline = !onlyOffline || opt.code == AUTO_CODE || opt.supportsOffline
            val matchesQuery = foldedQuery.isEmpty() || opt.searchKey.contains(foldedQuery)
            matchesOffline && matchesQuery
        }
    }
}
