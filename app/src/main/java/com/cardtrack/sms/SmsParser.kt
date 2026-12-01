package com.cardtrack.sms

import com.cardtrack.domain.Money
import java.time.LocalDate

enum class SmsKind { SPEND, REFUND, PAYMENT, STATEMENT }

data class ParsedSms(
    val kind: SmsKind,
    /** Spend / refund / payment amount. For STATEMENT this is the total amount due. */
    val amountPaise: Long,
    val bank: String,
    val cardLast4: String?,
    val merchant: String?,
    val availableLimitPaise: Long?,
    val minDuePaise: Long? = null,
    val dueDate: LocalDate? = null,
    val isUpi: Boolean = false,
    val isDebitCard: Boolean = false,
    /** Paid straight from a bank account (UPI / net banking); [cardLast4] then holds the account's last digits. */
    val isBankAccount: Boolean = false,
    /** For a card bill paid from a bank account: the credit card it pays, when the SMS names it. */
    val paidCardLast4: String? = null,
)

/**
 * [parsed] when the message counts; otherwise [reason] says why not.
 * [unsure] means the app couldn't work the message out (worth a look), rather than skipping it on purpose.
 */
data class Verdict(val parsed: ParsedSms?, val reason: String?, val unsure: Boolean = false)

/**
 * Reads Indian bank credit-card alert SMS. Pure Kotlin so it can be unit tested on the JVM.
 *
 * Returns null for anything that is not a completed card transaction, payment or statement:
 * OTPs, declined transactions, promotions, "will be debited" reminders, bank-account debits,
 * and messages sent from personal phone numbers (common scam pattern).
 */
object SmsParser {

    const val UNKNOWN_BANK = "Card"

    /** Bump whenever the rules change so stored messages get re-checked. */
    const val VERSION = 5

    private val IC = RegexOption.IGNORE_CASE
    private const val NUM = """([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    private const val CUR = """(?:\brs\.?|\binr|₹)"""

    private val amountRx = Regex("""$CUR\s*$NUM""", IC)

    private val cardMentionRx = Regex("""\bcard\b|\bcc\b|credit\s*card""", IC)
    private val cardRx = Regex(
        """\bcard\b(?:\s*(?:no\.?|number|num|ending(?:\s+(?:with|in))?))?\s*[:\-]?\s*(?:[x*•.]+\s*)?(\d{4,5})(?!\d)""",
        IC,
    )
    private val maskedRx = Regex("""(?:[x*•]{2,}|\bending(?:\s+(?:with|in))?)\s*[x*•]*\s*(\d{4,5})(?!\d)""", IC)

    private val availRx = Regex(
        """\b(?:avl|avbl|available|avail)\.?\s*(?:credit\s*|cr\.?\s*)?(?:lmt|limit|bal|balance)\.?\s*(?:is\s*|:|-|=)?\s*(?:$CUR\s*)?$NUM""",
        IC,
    )

    private val otpRx = Regex("""\botp\b|one[\s-]?time[\s-]?password|verification code""", IC)

    /** An actual code next to the OTP wording. Real alerts only say "never share your OTP". */
    private val otpCodeRx = Regex(
        """\b(?:otp|one[\s-]?time[\s-]?password|verification\s+code)\b\s*(?:is\s*)?[:\-]?\s*\d{4,8}\b|""" +
            """\b\d{4,8}\s+is\s+(?:the\s+|your\s+)?(?:otp|one[\s-]?time|verification|secure\s+code)|""" +
            """\b(?:otp|one[\s-]?time[\s-]?password)\b.{0,140}?\bis\s*:?\s*\d{4,8}\b""",
        IC,
    )

    /** Authentication requests: money is about to move, it hasn't yet. */
    private val pendingRx = Regex(
        """\bto\s+be\s+(?:debited|charged|paid)\b|\bto\s+(?:authori[sz]e|authenticate|complete\s+(?:the|your|this)\s+(?:transaction|txn|payment))|\bfor\s+authori[sz]ation\b|\bis\s+(?:pending|on\s+hold|being\s+processed)\b|\bblocked\s+(?:on|against)\s+your\b""",
        IC,
    )

    /** Bill reminders: "... is due on 15-12. Ignore if already paid." */
    private val reminderRx = Regex(
        """\balready\s+(?:been\s+)?(?:paid|made)\b|\bignore\s+if\b|\bplease\s+ignore\b|\b(?:is|are|was|falls?|becomes?)\s+(?:over)?due\b|\bdue\s+(?:on|by|date|today|tomorrow|in\s+\d)\b|\boverdue\b|\bpast\s+due\b|\bpay\s+(?:now|by|before|today|on\s+time|your\s+(?:bill|dues?|card))\b|\blate\s+(?:payment\s+)?(?:fee|charge)|\breminder\b""",
        IC,
    )

    /** Setting up / changing an autopay or e-mandate (states a maximum, nothing is spent). */
    private val mandateSetupRx = Regex(
        """(?:e-?\s*mandate|\bmandate\b|standing\s+instruction|\bsi\b|auto\s*-?\s*pay|recurring\s+payment).{0,140}?\b(?:regist|creat|set\s*-?\s*up|setting\s+up|activat|modif|revok|cancel|paus|max(?:imum)?\s+(?:amount|amt|limit|of)|up\s*to\b)|""" +
            """\b(?:regist|creat|set\s*-?\s*up|setting\s+up|activat|modif|revok|cancel|paus)\w*\b.{0,100}?(?:e-?\s*mandate|\bmandate\b|standing\s+instruction|\bsi\b|auto\s*-?\s*pay|recurring\s+payment)""",
        IC,
    )

    /** Spend summaries and reward milestones, not single transactions. */
    private val summaryRx = Regex(
        """\b(?:this|last|previous|current)\s+(?:month|week|year|billing\s+cycle|cycle|statement\s+period)\b|\bso\s+far\b|\btotal\s+spends?\b|\bspends?\s+summary\b|\bmilestone\b|\bmonth[\s-]+to[\s-]+date\b|\bin\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*(?:\s+\d{2,4})?\s*[.,!]""",
        IC,
    )

    /** Marketing that quotes your real spends or bill: "Convert Rs.1,01,625 spent ... to SmartEMI". */
    private val emiOfferRx = Regex(
        """\bconvert\b.{0,120}?\b(?:smart\s*)?emis?\b|\bsplit\b.{0,120}?\b(?:smart\s*)?emis?\b|\bpaid\s+in\s+parts\b|\bsmart\s*emis?\b|\bpre-?qualified\b|\bearn\s+up\s*to\b|\breward\s+points?\s+on\s+every\b|\bcheck\s+(?:your\s+)?eligibility\b""",
        IC,
    )

    /** "Refund initiated" comes days before the card is actually credited (which has its own SMS). */
    private val refundPendingRx = Regex("""\binitiated\b""", IC)
    private val refundDoneRx = Regex("""\b(?:has\s+been|have\s+been|was|is)\s+(?:credited|adjusted|reversed)\b|\badjusted\s+against\b""", IC)

    /** DLT sender IDs end in -P for promotional, -S service, -T transactional, -G government. */
    private val promoSenderRx = Regex("""-P$""", IC)

    // ---- Payments straight from a bank account (UPI, net banking, debit card via the account) ----

    private val accountRefRx = Regex(
        """(?<!card\s)(?<!card)\b(?:a/c|acct|account|ac)\.?(?:\s*no\.?)?\s*[:\-]?\s*[x*•.]*\s*(\d{3,6})\b""",
        IC,
    )
    private val accountDebitRx = Regex("""\b(?:sent|debited|deducted|paid|transferred|trf|withdrawn)\b""", IC)
    private val moneyInRx = Regex("""\b(?:credited|received|deposited)\b""", IC)
    /** Paying a credit card bill from the account: the card purchases are already counted. */
    private val cardBillRx = Regex(
        """\bcred(?:\s+club)?\b|credit\s*card|\bcc\s*(?:bill|payment)\b|\bcard\s+(?:bill|payment|dues)\b""",
        IC,
    )
    private val bankTransferRx = Regex(
        """\b(?:neft|rtgs|imps)\b|\bfund\s+transfer\b|\bself\s+transfer\b|\bto\s+(?:your\s+)?(?:own|self)\b""",
        IC,
    )
    /** SBI writes "debited by 500.0" without Rs. */
    private val debitedByRx = Regex("""\bdebited\s+(?:by|for|with)\s+(?:rs\.?\s*|inr\s*|₹\s*)?([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", IC)
    private val payeePatterns = listOf(
        // "to VPA name@okaxis"
        Regex("""\bto\s+(?:vpa\s+)?([a-z0-9.\-_]{2,}@[a-z0-9]{2,})""", IC),
        // SBI: "trf to NAME Refno 123"
        Regex("""\btrf\s+to\s+(.{2,60}?)(?=\s+ref|\s*\.|\s*$)""", IC),
        // HDFC: "To ARJUN MEHTA On 30/11/26", "To NETFLIX 24/10/26", "To OLA STORES On 16-11"
        Regex("""\bto\s+(.{2,60}?)\s+(?:on\s+)?\d{1,2}[/-]\d{1,2}(?:[/-]\d{2,4})?\b""", IC),
        // ICICI: "...; NAME credited"
        Regex(""";\s*(.{2,60}?)\s+credited\b""", IC),
        // Axis: "UPI/P2M/123456/NAME"
        Regex("""\bupi/p2[am]/\d+/([^/]{2,60}?)(?:/|\s+not\b|\s*$)""", IC),
        Regex("""\b(?:to|towards)\s+(.{2,60}?)(?=\s+on\b|\s+ref\b|\s+upi\b|\s*\.|\s*,|\s*$)""", IC),
    )

    /**
     * Money paid out of a bank account (UPI, net banking). Null when the message isn't about
     * an account at all, so the card rules get their turn.
     */
    private fun accountPayment(senderNorm: String, body: String, trusted: Boolean): Verdict? {
        fun no(reason: String) = Verdict(null, reason)
        val acct = accountRefRx.find(body) ?: return null
        if (!trusted && bankFromSender(senderNorm) == null) return null
        if (!accountDebitRx.containsMatchIn(body)) {
            return no(
                if (moneyInRx.containsMatchIn(body)) "Money received in your account. Only money going out is counted."
                else "An account update, not a payment.",
            )
        }
        if (promoRx.containsMatchIn(body)) return null
        if (withdrawRx.containsMatchIn(body)) return no("A cash withdrawal from your account. Cash spending isn't tracked.")
        if (bankTransferRx.containsMatchIn(body) && !cardBillRx.containsMatchIn(body)) {
            return no("A bank transfer (NEFT / IMPS / RTGS). Transfers aren't counted as spending.")
        }

        val amount = firstAmount(body, null)
            ?: debitedByRx.find(body)?.groupValues?.get(1)?.let(Money::parseToPaise)
            ?: return Verdict(null, "A payment from your bank account, but there's no amount Spent Tracker can read.", unsure = true)
        if (amount <= 0) return no("The amount is zero.")

        val payee = payeePatterns.firstNotNullOfOrNull { rx -> rx.find(body)?.groupValues?.get(1)?.let(::clean) }
            ?: findMerchant(body, false)
        val bank = detectBank(senderNorm, body).let { if (it == "SBI Card") "SBI" else it }
        // Paying a credit card bill (e.g. UPI to CRED): kept as a bill payment, never counted as spending,
        // because the card purchases it pays for are already counted.
        val isCardBill = cardBillRx.containsMatchIn(body)
        return Verdict(
            ParsedSms(
                kind = if (isCardBill) SmsKind.PAYMENT else SmsKind.SPEND,
                amountPaise = amount,
                bank = bank,
                cardLast4 = acct.groupValues[1].takeLast(4),
                merchant = payee,
                availableLimitPaise = null,
                isUpi = upiRx.containsMatchIn(body),
                isBankAccount = true,
                paidCardLast4 = if (isCardBill) cardRx.find(body)?.groupValues?.get(1)?.takeLast(4) else null,
            ),
            null,
        )
    }

    /** "AutoPay (E-mandate) Success! For Netflix Txn Amt: INR 649" — the same charge also gets a normal spend alert. */
    private val autopayDoneRx = Regex("""\bauto\s*-?\s*pay\b.{0,30}?\bsuccess""", IC)

    // Only used to tell "couldn't understand" apart from "skipped on purpose", never to drop a parsed transaction.
    private val rewardRx = Regex(
        """\breward\s*points?\b|\bcash\s*back\b.{0,60}?\b(?:request|redemption|redeem|processing|processed)\b|\brp\s+redemption\b""",
        IC,
    )
    private val limitInfoRx = Regex(
        """\blimit\b.{0,60}?\b(?:increase|enhance|upgrade|avail|modified|is\s+now)|\b(?:increas|enhanc|upgrad|rais)\w*\b.{0,60}?\blimit\b|\bas\s+limit\b|\bnew\s+limit\b|\blimit\s+modified\b|\bmore\s+credit\b""",
        IC,
    )
    private val marketingRx = Regex(
        """\bloans?\b|\bborrow\b|\d+(?:\.\d+)?\s*%\s*(?:p\.?\s*[ma]\b|p\.?\s*[ma]\.)|\bt\s*&\s*c\b|\btnc\b|\bproc(?:essing)?\.?\s*fee\b|\bfestive\b|\bdeal\b|\bclick\b|\bcheck\s+emi\b""",
        IC,
    )

    private val loanRx = Regex(
        """\bloan\b.{0,120}?\b(?:approv|disburs|sanction|booked|credited|processed|offer|eligib|avail)|\b(?:approv|disburs|sanction)\w*\b.{0,80}?\bloan\b""",
        IC,
    )
    private val withdrawRx = Regex("""\bwithdr[ae]wn?\b|\bwithdrawal\b|\bcash\s+(?:advance|withdrawal)\b""", IC)

    /** Money going to the card (paying the bill) from somewhere else. */
    private val billPayRx = Regex(
        """(?:credit\s*card|\bcard|\bcc)\s+(?:bill|payment|dues?|outstanding|o/s)\b|\bbill\s*pay(?:ment)?\b|\b(?:towards|to)\s+(?:your\s+)?(?:[a-z]+\s+){0,3}?(?:credit\s*card|\bcc\b)""",
        IC,
    )

    private val paidDoneRx = Regex("""\b(?:paid|debited|sent|transferred|deducted|made)\b""", IC)

    /** "Payment of Rs 499 using your credit card was successful" is a purchase, not a bill payment. */
    private val paidWithCardRx = Regex(
        """\b(?:using|with|through|by|via)\s+(?:your\s+)?(?:(?!towards\b|to\b|on\b|for\b|in\b|neft\b|imps\b|upi\b)[a-z]+\s+){0,3}(?:credit\s*card|card)\b""",
        IC,
    )
    private val strongSpendRx = Regex("""\b(?:spent|debited|charged)\b|\b(?:has been|was|is)\s+used\b|thank you for using""", IC)
    private val spendRx = Regex(
        """\b(?:spent|debited|charged|purchase|paid)\b|\b(?:has been|was|is)\s+used\b|thank you for using|\b(?:txn|trxn|transaction)\s+(?:of|for)\b""",
        IC,
    )
    private val declineRx = Regex(
        """\bdeclined\b|\bfailed\b|\bunsuccessful\b|not\s+(?:been\s+)?(?:successful|processed|approved|completed)|could\s+not\s+be\s+processed|insufficient""",
        IC,
    )
    private val ignoreRx = Regex(
        """(?:will|would|shall)\s+be\s+(?:debited|charged|deducted)|\bis\s+scheduled\b|\bpre-?debit\b|converted\s+(?:in)?to\s+emi|emi\s+(?:conversion|request|booked)""",
        IC,
    )
    private val promoRx = Regex(
        """\boffers?\b|pre-?approved|apply now|\beligible\b|congratulations|\bget\s+(?:up\s*to|flat)\b|\bvouchers?\b|limited period|\bupgrade\b|\bwin\b|\b\d{1,2}\s*%\s*off\b|\bt\s*&\s*c\s*apply\b""",
        IC,
    )
    private val refundRx = Regex("""\brefund(?:ed)?\b|\brevers(?:al|ed)\b|\bcashback\b.{0,40}\bcredited\b""", IC)
    private val creditedRx = Regex("""\bcredited\b""", IC)
    private val paymentWordRx = Regex("""\bpayment\b""", IC)
    private val paymentRx = Regex(
        """\bpayment\b.{0,80}?\b(?:received|credited|successful(?:ly)?|processed|posted|realis|realiz|accepted)|\b(?:received|credited)\b.{0,80}?\bpayment\b|thank\s+you\s+for\s+(?:your\s+|the\s+)?payment|\breceived\b.{0,60}?\btowards\b""",
        IC,
    )
    private val bankAccountRx = Regex(
        """\b(?:from|in|to)\s+(?:your\s+)?(?:a/c|acct|account|savings|ac\b)|""" +
            """(?<!card\s)(?<!card)\b(?:a/c|acct|account|ac)\.?\s*(?:no\.?|number)?\s*[:\-]?\s*[x*•.]+\s*\d{3,}""",
        IC,
    )
    private val creditWordRx = Regex("""credit\s*card|\bcc\b|\b(?:avl|avbl|available)\.?\s*(?:credit\s*|cr\.?\s*)?(?:lmt|limit)|\bo/s\b""", IC)

    private val statementRx = Regex("""\b(?:statement|stmt|e-?stmt)\b""", IC)
    private val totalDueRx = Regex(
        """\btotal\s*(?:amount|amt)?\.?\s*(?:due|outstanding|payable)?\s*(?:amount|amt)?\.?\s*(?:is\s*|:|-|of\s*)?\s*$CUR\s*$NUM""",
        IC,
    )
    private val minDueRx = Regex(
        """\bmin(?:imum)?\.?\s*(?:amount|amt)?\.?\s*(?:due|payable)?\s*(?:amount|amt)?\.?\s*(?:is\s*|:|-|of\s*)?\s*$CUR\s*$NUM""",
        IC,
    )
    private const val DATE =
        """(\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[-/ ](?:\d{1,2}|[a-z]{3,9})[-/ ,]+\d{2,4}|[a-z]{3,9}\s+\d{1,2},?\s+\d{4})"""
    private val dueDateRx = Regex(
        """(?:due\s*date|due\s*by|due\s*on|payable\s*by|pay\s*by|is\s+due|due)\s*(?:is\s*|:|-|on\s*)?\s*$DATE""",
        IC,
    )

    private val upiRx = Regex("""\bupi\b|\bvpa\b|[a-z0-9._\-]{2,}@[a-z]{2,}""", IC)
    private val debitCardRx = Regex("""debit\s*card|\bblock\s+dc\b""", IC)
    private val phoneSenderRx = Regex("""\+?\d{7,}""")
    private val limitWordBefore = Regex("""(?:limit|lmt|bal|balance|due|outstanding)\W*$""", IC)

    // Where a merchant name ends.
    private const val STOP =
        """(?=\s+on\s+\d|\s+on\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)|\s+on\s+your|\s*\.\s|\s*\.$|\s+avl|\s+avbl|\s+available|\s+not\s+you|\s+if\s+not|\s+trxn|\s+txn|\s+ref\b|\s+upi\b|\s*\(|\s+for\s+(?:rs|inr)|\s+via\b|\s+using\b|\s+with\b|\s+-\s|\s+at\s+\d|\s*,|\s+dated|\s+total|\s+has\b|\s+is\b|\s+was\b|\s*$)"""

    private val merchantPatterns = listOf(
        // "at 3I INNOVATIONS" is a shop, "at 10:30" / "at 2 PM" is a time.
        Regex("""\bat\s+(?!\d{1,2}(?:[:.]\d|\s*(?:am|pm)\b))(.{2,60}?)$STOP""", IC),
        Regex(
            """\bon\s+\d{1,2}[-/ ][a-z0-9]{2,9}[-/ ]\d{2,4}(?:\s+at\s+[\d:]+\s*(?:am|pm)?)?\s+on\s+(.{2,60}?)$STOP""",
            IC,
        ),
        Regex("""\binfo\s*[:\-]?\s*(.{2,60}?)$STOP""", IC),
        Regex("""\bfrom\s+(?!your\b)(.{2,60}?)$STOP""", IC),
        Regex("""\btowards\s+(?!your\b)(.{2,60}?)$STOP""", IC),
        Regex("""\d{1,2}:\d{2}(?::\d{2})?\s+(?:ist\s+)?(.{2,60}?)(?=\s+avl|\s+avbl|\s+available|\s+not\s+you|\s*\.\s|\s*$)""", IC),
    )
    private val vpaRx = Regex("""\b(?:to|towards|at)\s+(?:vpa\s+)?([a-z0-9.\-_]{2,}@[a-z0-9]{2,})""", IC)

    private val banks: List<Pair<String, List<String>>> = listOf(
        "HDFC Bank" to listOf("hdfc"),
        "ICICI Bank" to listOf("icici"),
        "SBI Card" to listOf("sbi card", "sbicard", "sbi credit", "sbicrd", "sbi"),
        "Axis Bank" to listOf("axis"),
        "Kotak" to listOf("kotak"),
        "IDFC FIRST" to listOf("idfc"),
        "Amex" to listOf("amex", "american express"),
        "AU Bank" to listOf("au bank", "au small", "aubank", "aubnk", "ausfbk"),
        "IndusInd" to listOf("indusind", "indusb", "indusl"),
        "Yes Bank" to listOf("yes bank", "yesbnk", "yesbank"),
        "RBL Bank" to listOf("rbl"),
        "HSBC" to listOf("hsbc"),
        "Standard Chartered" to listOf("standard chartered", "stanchart", "scbank", "stanch", "scbnk"),
        "OneCard" to listOf("onecard", "one card", "onecrd"),
        "Federal Bank" to listOf("federal", "fedbnk"),
        "Bank of Baroda" to listOf("bobcard", "bank of baroda", "bobcrd", "bobtxn", "bobsms", "bobfin"),
        "Citi" to listOf("citi"),
        "PNB" to listOf("pnb", "punjab national"),
        "Canara Bank" to listOf("canara", "canbnk"),
        "Union Bank" to listOf("union bank", "unionb"),
        "IDBI Bank" to listOf("idbi"),
        "Slice" to listOf("sliceit", "slicepay", "slice card"),
        "Uni Cards" to listOf("unicrd", "unicards", "uni card"),
        "Scapia" to listOf("scapia"),
        "Jupiter" to listOf("jupitr", "jupiter"),
        "Equitas" to listOf("equitas"),
        "Karur Vysya" to listOf("kvbank", "karur vysya"),
    )

    /**
     * @param trusted true for text the user typed or pasted (no sender to check).
     */
    fun parse(sender: String, rawBody: String, trusted: Boolean = false): ParsedSms? =
        explain(sender, rawBody, trusted).parsed

    /** Like [parse], but when a message isn't counted it also says why (shown in the SMS tester). */
    fun explain(sender: String, rawBody: String, trusted: Boolean = false): Verdict {
        fun no(reason: String) = Verdict(null, reason)
        val senderNorm = sender.replace(Regex("""[\s-]"""), "")
        if (!trusted && phoneSenderRx.matches(senderNorm)) {
            return no("Sent from a personal phone number. Banks never send card alerts from one, so it may be a scam.")
        }
        if (!trusted && promoSenderRx.containsMatchIn(sender.trim())) return no("Sent by a promotional sender (ID ends in -P).")

        val body = normalize(rawBody)
        if (body.length < 20) return no("Too short to be a bank alert.")

        val strong = strongSpendRx.containsMatchIn(body)
        val otp = "It's an OTP message. The spend is counted from the bank's alert once the payment goes through."
        if (otpCodeRx.containsMatchIn(body)) return no(otp)
        if (pendingRx.containsMatchIn(body)) return no("The money hasn't moved yet (authorisation, hold or pending).")
        if (declineRx.containsMatchIn(body)) return no("The transaction was declined or failed.")
        if (ignoreRx.containsMatchIn(body)) return no("It's about an upcoming debit or an EMI conversion, not a spend.")
        if (autopayDoneRx.containsMatchIn(body)) {
            return no("It's an autopay confirmation. The bank's own \"Spent\" alert for the same charge is what counts.")
        }
        if (mandateSetupRx.containsMatchIn(body)) {
            return no("It sets up or changes an autopay. Each autopay charge is counted when the bank reports it.")
        }
        if (loanRx.containsMatchIn(body)) return no("It's a loan offer or loan update, not a card spend.")
        if (emiOfferRx.containsMatchIn(body)) {
            return no("It's a bank offer (EMI, rewards, eligibility) that quotes an amount. It isn't a new spend.")
        }

        // UPI and other payments straight from a bank account.
        accountPayment(senderNorm, body, trusted)?.let { return it }

        if (otpRx.containsMatchIn(body) && !strong) return no(otp)
        if (promoRx.containsMatchIn(body) && !strong) return no("It looks like a promotion.")
        if (!cardMentionRx.containsMatchIn(body)) {
            return no("It doesn't mention a card or a payment from your bank account.")
        }

        if (withdrawRx.containsMatchIn(body) && !creditWordRx.containsMatchIn(body)) {
            return no("It's a cash withdrawal from a debit card.")
        }

        /** Not one of the known message types. Say so, unless it's clearly an ad or account info. */
        fun unknown(reason: String, hasAmount: Boolean): Verdict = when {
            reminderRx.containsMatchIn(body) -> no("It's a bill reminder, not a spend.")
            rewardRx.containsMatchIn(body) -> no("It's about reward points or cashback, not a spend.")
            limitInfoRx.containsMatchIn(body) -> no("It's about your card's credit limit, not a spend.")
            marketingRx.containsMatchIn(body) -> no("It looks like a promotion or offer.")
            else -> Verdict(null, reason, unsure = hasAmount)
        }

        val totalDueMatch = totalDueRx.find(body)
        val minDueMatch = minDueRx.find(body)

        var kind = when {
            refundRx.containsMatchIn(body) -> SmsKind.REFUND
            strong -> SmsKind.SPEND
            statementRx.containsMatchIn(body) && (totalDueMatch != null || minDueMatch != null) -> SmsKind.STATEMENT
            paymentRx.containsMatchIn(body) -> SmsKind.PAYMENT
            creditedRx.containsMatchIn(body) && !paymentWordRx.containsMatchIn(body) -> SmsKind.REFUND
            spendRx.containsMatchIn(body) -> SmsKind.SPEND
            else -> return unknown(
                "It mentions a card and an amount, but there's no spend, refund, bill payment or statement wording Spent Tracker knows.",
                amountRx.containsMatchIn(body),
            )
        }
        // A shop's "your payment using credit card was successful" is a purchase, not a bill payment.
        if (kind == SmsKind.PAYMENT && paidWithCardRx.containsMatchIn(body)) kind = SmsKind.SPEND

        val bankAccount = bankAccountRx.containsMatchIn(body)
        val creditWords = creditWordRx.containsMatchIn(body)
        when (kind) {
            SmsKind.SPEND -> {
                // "Rs 500 debited from A/c XX1234 ..." is a bank account, not a card.
                if (bankAccount) return no("The money left a bank account, not a credit card.")
                // "Bill of Rs X is due on ... ignore if already paid".
                if (!strong && reminderRx.containsMatchIn(body)) return no("It's a bill reminder, not a spend.")
                // Paying the card bill from a bank account or UPI app: a bill payment, never counted as spending.
                if (billPayRx.containsMatchIn(body)) {
                    if (!paidDoneRx.containsMatchIn(body)) return no("It's about paying a card bill, not a spend.")
                    kind = SmsKind.PAYMENT
                }
                if (withdrawRx.containsMatchIn(body) && !creditWords) return no("It's an ATM cash withdrawal from a debit card.")
            }
            SmsKind.REFUND -> {
                if (bankAccount && !creditWords) return no("The money was credited to a bank account, not a card.")
                if (refundPendingRx.containsMatchIn(body) && !refundDoneRx.containsMatchIn(body)) {
                    return no("The refund is only initiated. It's counted when the bank credits it to the card.")
                }
            }
            else -> Unit
        }

        val avail = availRx.find(body)
        val amount = when (kind) {
            SmsKind.STATEMENT -> totalDueMatch?.groupValues?.get(1)?.let(Money::parseToPaise)
                ?: minDueMatch?.groupValues?.get(1)?.let(Money::parseToPaise)
            else -> firstAmount(body, avail?.range)
        } ?: return unknown("It looks like a card transaction, but there's no amount in rupees (Rs, INR or ₹).", true)
        if (amount <= 0) return no("The amount is zero.")

        val last4 = (cardRx.find(body) ?: maskedRx.find(body))?.groupValues?.get(1)?.takeLast(4)
        // Shops, wallets and apps also send "paid using card" messages. Without the card number
        // there's no way to tell them apart from the bank's own alert, so only trust banks then.
        // Pasted text has no sender, so the bank has to be named in the message itself.
        val fromBank = if (trusted) detectBank("", body) != UNKNOWN_BANK else bankFromSender(senderNorm) != null
        if (last4 == null && !fromBank) {
            return no(
                if (trusted) "There's no card number or bank name in it, so it looks like a shop's or app's message, not a bank alert."
                else "Not from a bank and no card number in it, so it's probably a shop's or app's copy of a bank alert.",
            )
        }

        val isUpi = upiRx.containsMatchIn(body)
        val merchant = if (kind == SmsKind.SPEND || kind == SmsKind.REFUND) findMerchant(body, isUpi) else null
        // "You have spent Rs 45,000 this month" / "... unlocked your milestone".
        if (kind == SmsKind.SPEND && summaryRx.containsMatchIn(body) &&
            (merchant == null || body.contains("milestone", ignoreCase = true))
        ) return no("It's a spending summary, not a single transaction.")

        return Verdict(ParsedSms(
            kind = kind,
            amountPaise = amount,
            bank = detectBank(senderNorm, body),
            cardLast4 = last4,
            merchant = merchant,
            availableLimitPaise = avail?.groupValues?.get(1)?.let(Money::parseToPaise),
            minDuePaise = if (kind == SmsKind.STATEMENT) minDueMatch?.groupValues?.get(1)?.let(Money::parseToPaise) else null,
            dueDate = if (kind == SmsKind.STATEMENT) dueDateRx.find(body)?.groupValues?.get(1)?.let(::parseDate) else null,
            isUpi = isUpi,
            isDebitCard = debitCardRx.containsMatchIn(body) && !creditWords,
        ), null)
    }

    // Text copied out of a messaging app can carry no-break spaces and invisible marks
    // (zero-width space, direction marks, soft hyphen) that break word matching.
    private val oddSpaces = Regex("""[\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]""")
    private val invisible = Regex("""[\u200B-\u200F\u2060-\u2064\uFEFF\u00AD\u061C\u202A-\u202E]""")

    fun normalize(raw: String): String =
        raw.replace(invisible, "").replace(oddSpaces, " ").replace(Regex("""\s+"""), " ").trim()

    private fun firstAmount(body: String, exclude: IntRange?): Long? {
        for (m in amountRx.findAll(body)) {
            if (exclude != null && m.range.first in exclude) continue
            val before = body.substring(maxOf(0, m.range.first - 18), m.range.first)
            if (limitWordBefore.containsMatchIn(before)) continue
            val v = Money.parseToPaise(m.groupValues[1]) ?: continue
            if (v > 0) return v
        }
        return null
    }

    /** The bank, when the SMS came from one of its sender IDs (e.g. "AX-HDFCBK-S"). */
    fun bankFromSender(sender: String): String? {
        val s = sender.lowercase()
        return banks.firstOrNull { (_, keys) -> keys.any { s.contains(it.replace(" ", "")) } }?.first
    }

    fun detectBank(sender: String, body: String): String {
        bankFromSender(sender)?.let { return it }
        val b = body.lowercase()
        banks.firstOrNull { (_, keys) -> keys.any { b.contains(it) } }?.let { return it.first }
        return UNKNOWN_BANK
    }

    private fun findMerchant(body: String, isUpi: Boolean): String? {
        if (isUpi) vpaRx.find(body)?.let { m -> clean(m.groupValues[1])?.let { return it } }
        for (rx in merchantPatterns) {
            for (m in rx.findAll(body)) {
                clean(m.groupValues[1])?.let { return it }
            }
        }
        return null
    }

    private val legalSuffix = Regex("""\b(?:pvt\.?\s*ltd\.?|private\s+limited|limited|ltd\.?|llp|india\s+pvt)\b""", IC)
    private val acronyms = setOf("atm", "irctc", "iocl", "bpcl", "hpcl", "lic", "bsnl", "bses", "upi", "emi", "usa", "uk")

    /** KFC, PVR, HP stay upper-case; OIL, PAY, BAR become Oil, Pay, Bar. */
    private fun isAcronym(w: String): Boolean =
        w in acronyms || (w.length in 2..4 && w.all { it.isLetter() } && w.none { it in "aeiou" })

    // Payment-gateway prefixes: "PHP*Zepto", "RAZ*Zepto", "CAS*MAKEMYTRIP".
    private val gatewayPrefix = Regex("""^(?:raz|razorpay|php|cas|payu|pyu|ptm|paytm|bd|bdsi|ccav|cf|jp|eb|sq|pp|ing)\s*\*\s*""", IC)
    private val webPrefix = Regex("""^www\s*[.\s]\s*""", IC)
    private val webSuffix = Regex("""(?:\s+|\.)(?:co\s*\.?\s*in|com|in|net)$""", IC)
    private val processorSuffix = Regex("""(?:\s+(?:cybs|ecom|e\s+com))+$""", IC)
    // Bank SMS cut names at ~22 characters: "FLIPKART INTERNET PRIV", "MSP RETAIL PRIVATE LIM", "MAKEMYTRIP INDIA P".
    private val cutLegalSuffix = Regex(
        """\s+(?:p|pr|pri|priv|priva|privat|private|pvt|pv)(?:\s+(?:l|li|lim|limi|limit|limite|limited|ltd|lt))?$|\s+(?:lim|limi|limit|limite|ltd|lt)$""",
        IC,
    )

    private fun clean(raw: String): String? {
        var s = raw.trim().trim('.', ',', ':', ';', '-', '*', '/', '_').replace(Regex("""\s+"""), " ")
        if (s.isEmpty()) return null
        if (webPrefix.containsMatchIn(s)) s = s.replace(webPrefix, "").replace(webSuffix, "")
        s = s.replace(gatewayPrefix, "")
        val l = s.lowercase()
        if (l.isEmpty() || l.startsWith("http") || l.startsWith("your") || l.startsWith("you ") ||
            l.startsWith("not ") || l.startsWith("on ") || l == "you"
        ) return null
        s = s.replace(legalSuffix, "").trim().trim('.', ',', '-', ' ', '_')
        s = s.replace(processorSuffix, "")
        if (s.contains(' ')) s = s.replace(cutLegalSuffix, "")
        s = s.trim().trim('.', ',', '-', '_')
        if (s.length < 2 || s.none { it.isLetter() }) return null
        if (s.contains('@')) return s.lowercase()
        return s.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w ->
            val lw = w.lowercase()
            if (isAcronym(lw) || lw.first().isDigit()) w.uppercase() else lw.replaceFirstChar { it.uppercase() }
        }.take(40)
    }

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun parseDate(raw: String): LocalDate? {
        val t = raw.trim().replace(",", " ").replace(Regex("""\s+"""), " ")
        try {
            Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""").find(t)?.let { m ->
                val (y, mo, d) = m.destructured
                return LocalDate.of(y.toInt(), mo.toInt(), d.toInt())
            }
            Regex("""^(\d{1,2})[-/ ](\d{1,2}|[a-zA-Z]{3,9})[-/ ]+(\d{2,4})$""").find(t)?.let { m ->
                val (d, mo, y) = m.destructured
                val month = mo.toIntOrNull() ?: (months.indexOf(mo.take(3).lowercase()) + 1)
                if (month !in 1..12) return null
                return LocalDate.of(year(y), month, d.toInt())
            }
            Regex("""^([a-zA-Z]{3,9}) (\d{1,2}) (\d{4})$""").find(t)?.let { m ->
                val (mo, d, y) = m.destructured
                val month = months.indexOf(mo.take(3).lowercase()) + 1
                if (month !in 1..12) return null
                return LocalDate.of(y.toInt(), month, d.toInt())
            }
        } catch (e: Exception) {
            return null
        }
        return null
    }

    private fun year(y: String): Int = if (y.length == 2) 2000 + y.toInt() else y.toInt()
}
