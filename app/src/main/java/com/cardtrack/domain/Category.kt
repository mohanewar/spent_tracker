package com.cardtrack.domain

enum class Category(val label: String) {
    FOOD("Food & Dining"),
    GROCERIES("Groceries"),
    SHOPPING("Shopping"),
    TRAVEL("Travel & Transport"),
    FUEL("Fuel"),
    BILLS("Bills & Recharge"),
    RENT("Rent"),
    ENTERTAINMENT("Entertainment"),
    HEALTH("Health & Fitness"),
    EDUCATION("Education"),
    EMI("EMI & Loans"),
    TRANSFERS("Transfers"),
    OTHERS("Others"),
}

/**
 * Guesses a category from the merchant name. Users can override it; overrides are saved as
 * merchant rules and win over these defaults.
 */
object Categorizer {

    // Order matters: the first matching category wins (e.g. "amazon prime" before "amazon").
    private val rules: List<Pair<Category, List<String>>> = listOf(
        // Before FOOD so "Swiggy Instamart" is groceries, not a meal.
        Category.GROCERIES to listOf(
            "bigbasket", "blinkit", "zepto", "instamart", "dmart", "d mart", "avenue supermart",
            "jiomart", "grofers", "blink commerce", "reliance fresh", "reliance smart", "more retail", "spencer",
            "nature basket", "supermarket", "grocery", "kirana", "star bazaar", "ratnadeep",
        ),
        Category.FOOD to listOf(
            "swiggy", "zomato", "domino", "mcdonald", "kfc", "pizza", "burger", "starbucks",
            "cafe", "coffee", "restaurant", "eatery", "biryani", "chaayos", "haldiram", "bakery",
            "dine", "food", "barbeque", "eatsure", "faasos", "box8", "subway", "dunkin", "baskin",
            "eternal", "hungerbox", "restaur", "briyani", "grill", "kitchen", "dhaba", "bhavan", "bakes", "chaat", "juice",
            "ice cream", "tea", "bun", "veg",
        ),
        Category.FUEL to listOf(
            "petrol", "fuel", "hpcl", "bpcl", "iocl", "indian oil", "indianoil", "bharat petroleum",
            "hindustan petroleum", "shell", "nayara", "filling station", "service station", "energy",
        ),
        Category.TRAVEL to listOf(
            "uber", "ola", "rapido", "irctc", "makemytrip", "make my trip", "goibibo", "indigo",
            "air india", "vistara", "akasa", "spicejet", "redbus", "cleartrip", "yatra", "ixigo",
            "metro", "fastag", "parking", "airport", "railway", "easemytrip", "booking.com",
            "airbnb", "oyo", "hotel", "namma yatri", "blusmart",
            "travel", "travels", "resort", "holiday", "airasia", "motors", "automotive", "tours",
        ),
        Category.ENTERTAINMENT to listOf(
            "netflix", "spotify", "hotstar", "disney", "prime video", "amazon prime", "bookmyshow", "book my show",
            "pvr", "inox", "cinepolis", "youtube", "sonyliv", "zee5", "jiocinema", "steam",
            "playstation", "xbox", "gaming", "apple.com", "google play", "district",
        ),
        // "rent" matches only as a word, so "parent" and "current" don't count; RentoMojo furniture stays in Bills.
        Category.RENT to listOf(
            "rent", "house rent", "room rent", "nobroker", "no broker", "rentpay", "rent pay", "landlord",
        ),
        Category.BILLS to listOf(
            "airtel", "jio", "vodafone", "vi", "bsnl", "electricity", "bescom", "tneb",
            "tangedco", "msedcl", "bses", "tata power", "adani", "broadband", "act fibernet",
            "hathway", "tata play", "dish tv", "gas", "recharge", "bill", "bbps", "insurance",
            "lic", "municipal", "billdesk", "fiber", "fibre", "asianet",
            "rentomojo", "anthropic", "claude", "openai", "chatgpt", "microsoft", "icloud", "subscription",
        ),
        Category.HEALTH to listOf(
            "pharma", "pharmacy", "apollo", "medplus", "1mg", "pharmeasy", "netmeds", "hospital",
            "clinic", "diagnostic", "practo", "health", "medical", "chemist", "cult.fit", "cultfit",
            "spa", "salon", "wellness", "ayurveda", "ayurvedic", "beauty", "parlour",
            "gym", "fitness",
        ),
        Category.EDUCATION to listOf(
            "udemy", "coursera", "byju", "unacademy", "school", "college", "university", "edu",
            "books", "kindle", "course",
        ),
        Category.EMI to listOf("emi", "loan", "bajaj fin", "nach"),
        Category.SHOPPING to listOf(
            "amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "tatacliq",
            "croma", "reliance digital", "vijay sales", "decathlon", "ikea", "lifestyle",
            "westside", "pantaloons", "h&m", "zara", "uniqlo", "shoppers stop", "lenskart",
            "firstcry", "mall", "store", "retail", "mart", "trends",
            "lulu", "zudio", "silks", "sarees", "textiles", "fashion", "vogue", "perfume", "mr diy", "minimalist", "max",
            "jewel", "footwear", "bata", "electronics", "shop",
        ),
    )

    private val tokenSplit = Regex("[^a-z0-9.&]+")

    // Words that mark a business, so "KIRAN R" is a person but "SRI SP ENTERPRISES" isn't.
    private val businessWords = setOf(
        "store", "stores", "shop", "enterprises", "enterprise", "agency", "agencies", "traders", "trading", "hub",
        "energy", "fiber", "fibre", "technologies", "tech", "retail", "mart", "services", "service", "solutions",
        "pvt", "ltd", "limited", "private", "india", "foods", "food", "hotel", "cafe", "bakery", "medical", "medicals",
        "pharma", "centre", "center", "motors", "automotive", "industries", "indus", "club", "company", "co",
        "corporation", "and", "&", "the", "of", "for", "sons", "brothers", "bros", "associates", "systems",
        "restaurant", "hospital", "clinic", "school", "college", "academy", "travels", "tours", "fuels", "fuel",
        "textiles", "silks", "jewellers", "garments", "electricals", "electronics", "mobiles", "bazaar", "bazar",
        "market", "supermarket", "dairy", "farm", "kitchen", "lodge", "residency", "plaza", "mall", "infotech",
        "payments", "insurance", "finance", "bank", "on", "delivery", "play", "pay",
    )

    /**
     * For UPI / bank payments: the usual keyword rules, and a person's name (e.g. "KIRAN R",
     * "ANIL KUMAR P S") becomes [Category.TRANSFERS].
     */
    fun categorizePayee(payee: String): Category {
        val c = categorize(payee)
        if (c != Category.OTHERS) return c
        return if (looksLikePerson(payee)) Category.TRANSFERS else Category.OTHERS
    }

    fun looksLikePerson(name: String): Boolean {
        if (name.contains('@') || name.any { it.isDigit() }) return false
        val words = name.lowercase().split(Regex("""[\s.]+""")).filter { it.isNotEmpty() }
        if (words.size !in 2..5) return false
        if (words.any { it in businessWords }) return false
        return words.all { w -> w.all { it.isLetter() } }
    }

    fun categorize(merchant: String): Category {
        val m = merchant.lowercase()
        val tokens = m.split(tokenSplit).filter { it.isNotEmpty() }.toSet()
        for ((category, words) in rules) {
            if (words.any { matches(m, tokens, it) }) return category
        }
        return Category.OTHERS
    }

    // Short keywords ("ola", "vi", "emi", "lic") must match a whole word, otherwise
    // "cola" would be Travel and "premium" would be EMI.
    // A plural also counts: "fuels", "cafes".
    private fun matches(m: String, tokens: Set<String>, keyword: String): Boolean =
        if (keyword.length <= 4 && !keyword.contains(' ')) keyword in tokens || "${keyword}s" in tokens else m.contains(keyword)
}
