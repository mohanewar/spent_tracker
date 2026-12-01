package com.cardtrack.sms

import com.cardtrack.domain.Alerts
import com.cardtrack.domain.CardMath
import com.cardtrack.domain.Categorizer
import com.cardtrack.domain.Category
import com.cardtrack.domain.Money
import com.cardtrack.domain.Period
import com.cardtrack.domain.PeriodType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SmsParserTest {

    private fun spend(sender: String, body: String): ParsedSms {
        val p = SmsParser.parse(sender, body)
        assertNotNull("Expected a parse for: $body", p)
        return p!!
    }

    @Test fun hdfcClassic() {
        val p = spend(
            "AX-HDFCBK",
            "Rs.1,250.00 spent on HDFC Bank Card x1234 at AMAZON PAY INDIA on 2026-11-29:14:22:10.Avl bal: Rs.45,000.00 Not You? Call 18002586161",
        )
        assertEquals(SmsKind.SPEND, p.kind)
        assertEquals(125000L, p.amountPaise)
        assertEquals("HDFC Bank", p.bank)
        assertEquals("1234", p.cardLast4)
        assertEquals("Amazon Pay India", p.merchant)
        assertEquals(4500000L, p.availableLimitPaise)
    }

    @Test fun hdfcNewFormat() {
        val p = spend(
            "VM-HDFCBK-S",
            "Spent Rs.500 On HDFC Bank Card 1234 At SWIGGY On 2026-11-25:20:13:11 Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 1234 to 7308080808",
        )
        assertEquals(SmsKind.SPEND, p.kind)
        assertEquals(50000L, p.amountPaise)
        assertEquals("1234", p.cardLast4)
        assertEquals("Swiggy", p.merchant)
    }

    @Test fun icici() {
        val p = spend(
            "VM-ICICIT",
            "INR 1,499.00 spent using ICICI Bank Card XX5678 on 30-Nov-26 on AMAZON. Avl Limit: INR 98,501.00. If not you, call 1800 2662/SMS BLOCK 5678 to 9215676766.",
        )
        assertEquals(149900L, p.amountPaise)
        assertEquals("ICICI Bank", p.bank)
        assertEquals("5678", p.cardLast4)
        assertEquals("Amazon", p.merchant)
        assertEquals(9850100L, p.availableLimitPaise)
    }

    @Test fun sbiCard() {
        val p = spend(
            "JD-SBICRD",
            "Rs.2,000.00 spent on your SBI Credit Card ending 4321 at FLIPKART on 30/11/26. Trxn. not done by you? Report at https://sbicard.com/Dispute",
        )
        assertEquals(200000L, p.amountPaise)
        assertEquals("SBI Card", p.bank)
        assertEquals("4321", p.cardLast4)
        assertEquals("Flipkart", p.merchant)
    }

    @Test fun axisNewFormat() {
        val p = spend(
            "AD-AXISBK",
            "Spent INR 799 Axis Bank Card no. XX9876 30-11-26 14:22:11 IST ZOMATO Avl Limit: INR 54321.00 Not you? SMS BLOCK 9876 to 919951860002",
        )
        assertEquals(79900L, p.amountPaise)
        assertEquals("Axis Bank", p.bank)
        assertEquals("9876", p.cardLast4)
        assertEquals("Zomato", p.merchant)
        assertEquals(5432100L, p.availableLimitPaise)
    }

    @Test fun kotak() {
        val p = spend("BZ-KOTAKB", "Rs.350.00 spent on Kotak Credit Card x1111 on 30/11/2026 at UBER INDIA. Avl limit Rs.88,000.00")
        assertEquals("Kotak", p.bank)
        assertEquals("1111", p.cardLast4)
        assertEquals("Uber India", p.merchant)
        assertEquals(8800000L, p.availableLimitPaise)
    }

    @Test fun merchantCasing() {
        val p = spend("AX-HDFCBK", "Rs.1,850.00 spent on HDFC Bank Card x1234 at INDIAN OIL PETROL PUMP on 2026-11-30:14:02:10.")
        assertEquals("Indian Oil Petrol Pump", p.merchant)
        val k = spend("AX-HDFCBK", "Rs.350.00 spent on HDFC Bank Card x1234 at KFC MG ROAD on 2026-11-30:14:02:10.")
        assertEquals("KFC MG Road", k.merchant)
    }

    @Test fun amex() {
        val p = spend(
            "AD-AMEXIN",
            "Alert: You've spent INR 2,345.00 on your AMEX card ** 12345 at AMAZON on 30 November 2026 at 02:22 PM IST.",
        )
        assertEquals(234500L, p.amountPaise)
        assertEquals("Amex", p.bank)
        assertEquals("2345", p.cardLast4)
        assertEquals("Amazon", p.merchant)
    }

    @Test fun idfcFirst() {
        val p = spend(
            "AX-IDFCFB",
            "INR 600.00 spent on your IDFC FIRST Bank Credit Card ending XX2222 at SWIGGY on 30 NOV 2026 at 08:30 PM. Avl Limit: INR 1,20,000.00.",
        )
        assertEquals(60000L, p.amountPaise)
        assertEquals("IDFC FIRST", p.bank)
        assertEquals("2222", p.cardLast4)
        assertEquals("Swiggy", p.merchant)
        assertEquals(12000000L, p.availableLimitPaise)
    }

    @Test fun rupayCreditCardOnUpi() {
        val p = spend(
            "AX-HDFCBK",
            "Rs.120.00 debited from your HDFC Bank RuPay Credit Card XX3333 to VPA q12345678@ybl on 30-11-26. UPI Ref 433512345678",
        )
        assertEquals(SmsKind.SPEND, p.kind)
        assertTrue(p.isUpi)
        assertEquals("3333", p.cardLast4)
        assertEquals("q12345678@ybl", p.merchant)
    }

    @Test fun billPayment() {
        val p = spend("AX-HDFCBK", "Payment of Rs.15,000.00 has been credited to your HDFC Bank Credit Card XX1234 on 25-11-26. Thank you.")
        assertEquals(SmsKind.PAYMENT, p.kind)
        assertEquals(1500000L, p.amountPaise)
        assertEquals("1234", p.cardLast4)
    }

    @Test fun iciciPaymentWithMaskedAccount() {
        val p = spend(
            "VM-ICICIT",
            "Dear Customer, Payment of INR 15,000.00 has been received on your ICICI Bank Credit Card Account 4xxx5678 on 25-NOV-26. Thank you.",
        )
        assertEquals(SmsKind.PAYMENT, p.kind)
        assertEquals("5678", p.cardLast4)
    }

    @Test fun refund() {
        val p = spend(
            "VM-ICICIT",
            "Refund of Rs.499.00 from AMAZON has been credited to your ICICI Bank Credit Card XX5678 on 28-Nov-26.",
        )
        assertEquals(SmsKind.REFUND, p.kind)
        assertEquals(49900L, p.amountPaise)
        assertEquals("Amazon", p.merchant)
    }

    @Test fun hdfcStatement() {
        val p = spend(
            "AX-HDFCBK",
            "Your HDFC Bank Credit Card XX1234 statement has been generated. Total Amt Due: Rs.18,450.00, Min Amt Due: Rs.920.00, Payment Due Date: 15-12-2026.",
        )
        assertEquals(SmsKind.STATEMENT, p.kind)
        assertEquals(1845000L, p.amountPaise)
        assertEquals(92000L, p.minDuePaise)
        assertEquals(LocalDate.of(2026, 12, 15), p.dueDate)
    }

    @Test fun iciciStatement() {
        val p = spend(
            "VM-ICICIT",
            "ICICI Bank Credit Card XX5678 Statement is sent to your email. Total of Rs 18,450.00 or minimum of Rs 920.00 is due by 15-DEC-26.",
        )
        assertEquals(SmsKind.STATEMENT, p.kind)
        assertEquals(1845000L, p.amountPaise)
        assertEquals(92000L, p.minDuePaise)
        assertEquals(LocalDate.of(2026, 12, 15), p.dueDate)
    }

    @Test fun sbiStatement() {
        val p = spend(
            "JD-SBICRD",
            "E-stmt for SBI Credit Card ending 4321 dated 20/11/2026 has been sent. Total Amt Due Rs.12,000; Min Amt Due Rs.600; payable by 10/12/2026.",
        )
        assertEquals(SmsKind.STATEMENT, p.kind)
        assertEquals(1200000L, p.amountPaise)
        assertEquals(60000L, p.minDuePaise)
        assertEquals(LocalDate.of(2026, 12, 10), p.dueDate)
    }

    // ---- Messages that must be ignored ----

    @Test fun ignoresOtp() {
        assertNull(
            SmsParser.parse(
                "VM-ICICIT",
                "123456 is the OTP for txn of INR 1,499.00 at AMAZON on ICICI Bank card XX5678. OTP valid for 10 mins. Do not share it with anyone.",
            ),
        )
    }

    @Test fun ignoresDeclined() {
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Your transaction of Rs.5,000 at FLIPKART on HDFC Bank Credit Card XX1234 was declined due to insufficient limit.",
            ),
        )
    }

    @Test fun ignoresPromotion() {
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Spend Rs.5,000 on your HDFC Bank Credit Card XX1234 this month and get Rs.500 cashback! T&C apply.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Congratulations! Your HDFC Bank Credit Card XX1234 is eligible for a limit upgrade to Rs.3,00,000. Apply now.",
            ),
        )
    }

    @Test fun bankAccountDebitForBillPaymentIsABillPayment() {
        val p = spend("AX-HDFCBK", "Rs.15,000.00 debited from A/c XX9999 on 25-11-26 towards HDFC Bank Credit Card XX1234 payment.")
        assertEquals(SmsKind.PAYMENT, p.kind)
        assertEquals(1500000L, p.amountPaise)
        assertTrue(p.isBankAccount)
        assertEquals("9999", p.cardLast4)
        assertEquals("1234", p.paidCardLast4)
    }

    @Test fun ignoresUpcomingAutoDebit() {
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Rs.649 will be debited from your HDFC Bank Credit Card XX1234 on 05-12-26 towards NETFLIX for e-mandate.",
            ),
        )
    }

    @Test fun ignoresPhoneNumberSenders() {
        assertNull(SmsParser.parse("+919876543210", "Rs.1,250.00 spent on HDFC Bank Card x1234 at AMAZON on 2026-11-29."))
    }

    // ---- Found on a real phone: messages that inflated spending ----

    @Test fun ignoresOtpWithSpendWords() {
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "OTP 482913 for txn of Rs 1,00,000.00 to be charged on your HDFC Bank Credit Card ending 1234 at MAKEMYTRIP. Valid for 5 mins. Do not share.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "JD-SBICRD",
                "845123 is your One Time Password for the transaction of Rs.1,00,000.00 debited on SBI Card ending 4321 at FLIPKART. Do not share it with anyone.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "VM-ICICIT",
                "Dear Cardmember, OTP for transaction of INR 1,00,000.00 at AMAZON charged on ICICI Bank Credit Card XX5678 is 551234. Do not share.",
            ),
        )
    }

    @Test fun keepsSpendWithNeverShareOtpFooter() {
        val p = spend(
            "JD-SBICRD",
            "Rs.500.00 spent on your SBI Credit Card ending 4321 at SWIGGY on 10/11/26. Never share your OTP or PIN with anyone.",
        )
        assertEquals(SmsKind.SPEND, p.kind)
        assertEquals(50000L, p.amountPaise)
    }

    @Test fun ignoresBillReminders() {
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Your HDFC Bank Credit Card XX1234 bill of Rs 25,000.00 is due on 15-12-2026. Please ignore if already paid.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "AD-AXISBK",
                "Reminder: Min. amount of Rs.1,250 on your Axis Bank Credit Card XX9876 is due by 05-12-26. If already paid, please ignore.",
            ),
        )
    }

    @Test fun ignoresAutopaySetup() {
        assertNull(
            SmsParser.parse(
                "BZ-KOTAKB",
                "Thank you for using your Kotak Credit Card x1111 for setting up an e-mandate for NETFLIX with max amount Rs 1,00,000.00.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "JD-SBICRD",
                "E-mandate registered on your SBI Credit Card ending 4321 for Rs 15,000.00 for YOUTUBE PREMIUM. Rs 2 has been debited for verification.",
            ),
        )
    }

    @Test fun keepsAutopayCharge() {
        val p = spend("AX-HDFCBK", "Rs.649.00 debited via e-mandate on your HDFC Bank Credit Card XX1234 for NETFLIX on 05-12-26.")
        assertEquals(SmsKind.SPEND, p.kind)
        assertEquals(64900L, p.amountPaise)
    }

    @Test fun ignoresSpendSummaries() {
        assertNull(
            SmsParser.parse(
                "AD-AXISBK",
                "You have spent Rs 45,320 on your Axis Bank Credit Card XX9876 this month. Track your spends on the Axis Mobile app.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Yay! You have spent Rs 1,00,000 on your HDFC Bank Credit Card XX1234 from 1 Apr 2026 and unlocked your milestone benefit.",
            ),
        )
    }

    @Test fun payingTheCardBillFromElsewhereIsABillPayment() {
        val upi = spend("AX-HDFCBK", "You have paid Rs 25,000.00 towards your SBI Credit Card ending 4321 via UPI. UPI Ref 433512345678.")
        assertEquals(SmsKind.PAYMENT, upi.kind)
        assertEquals(2500000L, upi.amountPaise)
        assertEquals("4321", upi.cardLast4)
        val acct = spend(
            "AX-HDFCBK",
            "Your A/c XX9999 is debited for Rs 25,000.00 towards Credit Card payment of card XX1234. Avl Bal Rs 50,000.00",
        )
        assertEquals(SmsKind.PAYMENT, acct.kind)
        assertEquals(2500000L, acct.amountPaise)
        assertEquals("1234", acct.paidCardLast4)
        // Still not a payment: a reminder to pay.
        assertNull(SmsParser.parse("AX-HDFCBK", "Pay your HDFC Bank Credit Card XX1234 bill of Rs 25,000 by 15-12-26 to avoid late fees."))
    }

    @Test fun keepsBillPaymentReceivedByCard() {
        val p = spend("AD-AXISBK", "Payment of INR 15,000.00 received via NEFT towards your Axis Bank Credit Card XX9876 on 25-11-26. Thank you.")
        assertEquals(SmsKind.PAYMENT, p.kind)
    }

    @Test fun ignoresBankAccountCreditsAndLoans() {
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Rs.50,000.00 credited to your A/c XX9999 on 25-11-26 by NEFT from ACME PVT LTD. Avl bal Rs 1,20,000. To block your debit card SMS BLOCK DC 5678 to 7308080808",
            ),
        )
        assertNull(
            SmsParser.parse(
                "AX-HDFCBK",
                "Your Insta Loan of Rs 1,00,000 on HDFC Bank Credit Card XX1234 has been approved and will be credited to your account.",
            ),
        )
    }

    @Test fun ignoresAtmWithdrawal() {
        assertNull(
            SmsParser.parse(
                "BZ-KOTAKB",
                "Thank you for using your Kotak Debit Card x5678 for ATM cash withdrawal of Rs 10,000.00 on 10-11-26 at KOTAK ATM MG ROAD.",
            ),
        )
    }

    @Test fun ignoresShopConfirmationWithoutCardNumber() {
        assertNull(
            SmsParser.parse("VM-MYNTRA", "Your payment of Rs.2,499 using HDFC Credit Card for order 4031 on MYNTRA was successful."),
        )
        // Pasted into the tester it needs a card number or bank name, like a real bank alert has.
        assertNotNull(SmsParser.parse("TEST-SMS", "Rs 500 spent on your credit card XX1234 at ZOMATO on 10-11-26", trusted = true))
        assertNotNull(SmsParser.parse("TEST-SMS", "Rs 500 spent on your HDFC Bank credit card at ZOMATO on 10-11-26", trusted = true))
        assertNull(
            SmsParser.parse(
                "TEST-SMS",
                "Dear RAVI CC , Thank you for your purchase @ Apollo Pharmacy. Click here to download your bill for Rs.446.95",
                trusted = true,
            ),
        )
        assertNull(
            SmsParser.parse(
                "TEST-SMS",
                "Your Swiggy Money is credited with a Gift card of ₹29.00 for Swiggy money top-up. Total balance is ₹29.00.",
                trusted = true,
            ),
        )
    }

    @Test fun hdfcOldCreditFormatIsNotDebit() {
        val p = spend(
            "AX-HDFCBK",
            "ALERT:You've spent Rs.500.00 on CREDIT Card xx1234 at AMAZON on 2026-11-10:12:00:00.Avl bal - Rs.45,000.00, curr o/s - Rs.5,000.00.Not you?Call 18002586161.",
        )
        assertEquals(50000L, p.amountPaise)
        assertEquals("Amazon", p.merchant)
        assertEquals(false, p.isDebitCard)
    }

    @Test fun hdfcDebitCardIsMarkedDebit() {
        val p = spend(
            "AX-HDFCBK",
            "Spent Rs.500 From HDFC Bank Card x5678 At DMART On 2026-11-10:12:00:00 Bal Rs.1000 Not You? Call 18002586161/SMS BLOCK DC 5678 to 7308080808",
        )
        assertEquals(50000L, p.amountPaise)
        assertEquals("5678", p.cardLast4)
        assertTrue(p.isDebitCard)
    }

    // ---- HDFC formats from a real inbox (card numbers changed) ----

    @Test fun ignoresHdfcEmiOffersQuotingRealAmounts() {
        assertNull(
            SmsParser.parse(
                "BP-HDFCBN-P",
                "HDFC Bank Credit Card 1234 bill of Rs. 64210.55 can be paid in parts. Convert txns into EMIs. Check\neligibility:https://1.hdfc.bank.in/HDFCBK/s/x",
            ),
        )
        // Same text from a non-promotional header must still be ignored.
        assertNull(
            SmsParser.parse(
                "AX-HDFCBN",
                "More spends, smaller payments. Convert Rs.87450 spent on your HDFC Bank Credit Card ending xx1234 to SmartEMI: https://1.hdfc.bank.in/HDFCBK/a/x T&C",
            ),
        )
        assertNull(
            SmsParser.parse(
                "VM-HDFCBN",
                "Hurry! Split Rs.18230.40 spent on HDFC Bank Credit Card x1234  into SmartEMIs. Lower monthly outgo, easy approval! https://hdfcbk.io/x  T&C",
            ),
        )
        assertNull(
            SmsParser.parse(
                "JX-KOTAKB",
                "Earn up to 8 reward points on every Rs.150 spent with your FREE pre-qualified Kotak Credit Card. Get your card now https://1.kotak.bank.in/x T&C",
            ),
        )
    }

    @Test fun ignoresShopPromotionsWhenPasted() {
        assertNull(
            SmsParser.parse(
                "TEST-SMS",
                "Get Exchange Value upto Rs.400 for your Old clothes + upto 50% OFF on New purchase @FASHION FACTORY. " +
                    "Extra 10% off with SBI Credit Card. T&C Apply.",
                trusted = true,
            ),
        )
    }

    @Test fun ignoresPromotionalSenders() {
        assertNull(SmsParser.parse("BP-HDFCBN-P", "Rs.500 spent on HDFC Bank Card x1234 at AMAZON on 2026-11-29."))
    }

    @Test fun hdfcCurrentSpendFormat() {
        val p = spend(
            "AD-HDFCBK-S",
            "Spent Rs.1234.50 On HDFC Bank Card 1234 At REDBUS On 2026-11-08:09:37:53.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 1234 to 7308080808",
        )
        assertEquals(123450L, p.amountPaise)
        assertEquals("1234", p.cardLast4)
        assertEquals("Redbus", p.merchant)
        assertEquals(false, p.isDebitCard)
    }

    @Test fun hdfcPaymentFormats() {
        val a = spend(
            "AD-HDFCBK-S",
            "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs. 54321.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 1234 ON 3-11-2026.YOUR AVAILABLE LIMIT IS RS. 187500.5",
        )
        assertEquals(SmsKind.PAYMENT, a.kind)
        assertEquals(5432100L, a.amountPaise)
        val b = spend(
            "VD-HDFCBK",
            "HDFC Bank Cardmember, Online Payment of Rs.19876 vide Ref# 000TESTREF00001 was credited to your card ending 1234 On 01/DEC/2024_value Date 01/DEC/2024",
        )
        assertEquals(SmsKind.PAYMENT, b.kind)
        assertEquals(1987600L, b.amountPaise)
    }

    @Test fun hdfcRefundCountsButRefundInitiatedDoesNot() {
        val p = spend(
            "AX-HDFCBK-S",
            "Alert! Rs. 275 refunded by SWIGGY E COM             BANGALORE    IN on 12/NOV/2026 & adjusted against HDFC Bank Credit Card 1234 View updated balance here:https://1.hdfc.bank.in/x",
        )
        assertEquals(SmsKind.REFUND, p.kind)
        assertEquals(27500L, p.amountPaise)
        assertNull(
            SmsParser.parse(
                "VM-HDFCBN-S",
                "Refund initiated: Amt: Rs.1500.25 on HDFC Bank Credit Card 1234.To receive your Refund,please update your Bank details:https://1.hdfc.bank.in/x TnC.",
            ),
        )
        assertNull(
            SmsParser.parse(
                "JD-GOIBIB-S",
                "Dear Customer, the refund of INR 3,100 has been initiated for your booking cancelled on 14-Mar-2025. Mode of Payment: HDFC Bank Card (******1234) " +
                    "Refund Amount: INR 3,100. The amount will be credited in HDFC Bank Card (******1234) by 28-Mar-2025.",
            ),
        )
    }

    @Test fun hdfcStatementWithDueAmtWording() {
        val p = spend(
            "AD-HDFCBK",
            "HDFC Bank Credit Card XX1234 Statement: Total due amt: Rs.28,600.00 Min due amt: Rs.6,900.00 Due by:03-08-2025. View statement here:https://hdfcbk.io/x",
        )
        assertEquals(SmsKind.STATEMENT, p.kind)
        assertEquals(2860000L, p.amountPaise)
        assertEquals(690000L, p.minDuePaise)
        assertEquals(LocalDate.of(2025, 8, 3), p.dueDate)
        val q = spend(
            "AD-HDFCBK-S",
            "HDFC Bank Credit Card XX1234 Statement:\nTotal due: Rs.39,800.00\nMin.due: Rs.7,200.00\nPay by 03-09-2025\nView: https://hdfcbk.io/x",
        )
        assertEquals(3980000L, q.amountPaise)
        assertEquals(720000L, q.minDuePaise)
        assertEquals(LocalDate.of(2025, 9, 3), q.dueDate)
    }

    @Test fun ignoresHdfcAutopayNoticesAndAccountDebits() {
        assertNull(
            SmsParser.parse(
                "AD-HDFCBK-S",
                "AutoPay Alert!\nYour HDFC Bank Credit Card 1234 bill\nTotal Amt: Rs.54321\nwill be deducted from your A/C 9999 on 03/NOV/2026. Ignore if paid",
            ),
        )
        val paid = spend("AD-HDFCBK-S", "Alert!\nPaid Rs. 31870.00\nFor: Credit Card payment\nFrom HDFC Bank A/c XX9999\nVia Online Banking.")
        assertEquals(SmsKind.PAYMENT, paid.kind)
        assertEquals(3187000L, paid.amountPaise)
        assertNull(
            SmsParser.parse(
                "AD-HDFCBK",
                "Rs.400 withdrawn from HDFC Bank Card x5678 at +KORAMANGALA on 2025-01-25:13:00:23 Avl bal: 12345.67.Not You? Call 18002586161/SMS BLOCK DC 5678 to 7308080808",
            ),
        )
    }

    @Test fun cleansBankMerchantNames() {
        fun m(at: String) = spend(
            "AD-HDFCBK-S",
            "Spent Rs.100 On HDFC Bank Card 1234 At $at On 2026-11-08:09:37:53.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 1234 to 7308080808",
        ).merchant
        assertEquals("Amazon", m("WWW AMAZON IN"))
        assertEquals("Zepto", m("PHP*Zepto"))
        assertEquals("Zepto", m("RAZ*Zepto"))
        assertEquals("Zomato", m("ZOMATO CYBS"))
        assertEquals("Flipkart Internet", m("FLIPKART INTERNET PRIV"))
        assertEquals("Makemytrip India", m("CAS*MAKEMYTRIP INDIA P"))
        assertEquals("XYZ Retail", m("XYZ RETAIL PRIVATE LIM"))
        assertEquals("Golden Spoon Fami", m("..GOLDEN SPOON FAMI_"))
        assertEquals("Spotify* Premium Sub", m("SPOTIFY* PREMIUM SUB"))
        assertEquals("7K Innovations", m("7K INNOVATIONS"))
        assertEquals("Redbus L", m("ING*redbus L"))
        assertEquals(Category.GROCERIES, Categorizer.categorize("Swiggy Instamart"))
        assertEquals(Category.FOOD, Categorizer.categorize("Swiggy"))
    }

    // ---- SMS tester (pasted text) ----

    @Test fun pastedTextWithInvisibleCharactersStillParses() {
        val nbsp = "\u00A0"
        val zwsp = "\u200B"
        val pasted = "\u200ESpent${nbsp}Rs.${nbsp}430 On HDFC${nbsp}Bank Card${nbsp}1234 At Swig${zwsp}gy Instamart On 2026-11-02:10:15:00." +
            "Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 1234 to 7308080808\uFEFF"
        val v = SmsParser.explain("TEST-SMS", pasted, trusted = true)
        assertNotNull("reason: ${v.reason}", v.parsed)
        assertEquals(43000L, v.parsed!!.amountPaise)
        assertEquals("1234", v.parsed!!.cardLast4)
        assertEquals("Swiggy Instamart", v.parsed!!.merchant)
    }

    @Test fun pastedPaymentWithNoBreakSpace() {
        val v = SmsParser.explain(
            "TEST-SMS",
            "DEAR HDFCBANK CARDMEMBER, PAYMENT OF Rs.\u00A054321.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 1234 ON 3-11-2026.",
            trusted = true,
        )
        assertEquals(SmsKind.PAYMENT, v.parsed?.kind)
        assertEquals(5432100L, v.parsed?.amountPaise)
    }

    @Test fun testerExplainsWhyAMessageIsNotCounted() {
        fun why(body: String) = SmsParser.explain("TEST-SMS", body, trusted = true).reason ?: ""
        assertTrue(why("OTP is 112233 for txn of INR 640.00 at Zepto on HDFC Bank card ending 1234. Do not share OTP").contains("OTP"))
        assertTrue(why("Your Swiggy Money wallet was used for Rs 250 on order 123456.").contains("doesn't mention a card"))
        assertTrue(why("HDFC Bank Credit Card 1234 bill of Rs. 64210.55 can be paid in parts. Convert txns into EMIs.").contains("bank offer"))
        assertTrue(
            why("AutoPay (E-mandate) Cancelled! For Google Play Via: HDFC Bank CC 1234 SI Hub ID:abc TnC").contains("autopay"),
        )
        assertTrue(why("Statement Generated: For HDFC Bank Credit Card XX1234. View: https://x Pay: https://y").isNotEmpty())
        assertNull(SmsParser.explain("TEST-SMS", "Rs.350.00 spent on Kotak Credit Card x1111 at UBER INDIA", trusted = true).reason)
    }

    // ---- What goes to the Notifications screen ("couldn't understand") ----

    @Test fun flagsBankMessagesItCannotPlace() {
        val dispute = SmsParser.explain(
            "VD-HDFCBK-S",
            "Dispute Closed: Rs.1800 at M/s ACME RETAIL BANGALORE IN is now payable on your HDFC Bank card. Dispute is closed. Please check your email.",
        )
        assertNull(dispute.parsed)
        assertTrue(dispute.unsure)
        // A foreign-currency spend can't be counted in rupees: worth showing.
        val usd = SmsParser.explain("AD-HDFCBK-S", "Spent USD 20.00 On HDFC Bank Card 1234 At NETFLIX.COM On 2026-11-01:10:00:00.")
        assertNull(usd.parsed)
        assertTrue(usd.unsure)
    }

    @Test fun doesNotFlagAdsRewardsOrLimitNotices() {
        fun unsure(sender: String, body: String) = SmsParser.explain(sender, body).unsure
        assertEquals(false, unsure("AD-HDFCBK", "Dear Customer, Get a instant jumbo loan of Rs.500000 in your HDFC Bank Credit card with best interest rate. Click: https://x T&C"))
        assertEquals(false, unsure("JM-HDFCBN", "Rate Drop to 0.99% pm: Up to: Rs. 500000 Proc Fee: Rs. 0 Get HDFC Bank Loan on card instantly: https://x T&C"))
        assertEquals(false, unsure("JM-HDFCBK-S", "Reward Points Credited: 363 To HDFC Bank Credit Card 1234 On 03/SEP/2026 Towards 1% CashBack on all_other_SpendsCheck Here: https://x"))
        assertEquals(false, unsure("JX-HDFCBK-S", "Cashback Processing! We got your Rs. 1500.00 cashback request with HDFC Bank card 1234 for 1500 RP redemption on 20/11/2026. It's currently being processed."))
        assertEquals(false, unsure("JD-HDFCBN", "Dear Customer, Your credit limit is now Rs.200000 on your HDFC Bank Credit Card xx1234 Click to avail https://x"))
        assertEquals(false, unsure("AD-HDFCBK-S", "Withdrawn Rs.1000 From HDFC Bank Card x5678 At SBI MG ROAD On 2026-09-12:10:00:00 Bal Rs.54321.00 Not You? Call 18002586161/SMS BLOCK DC 5678 to 7308080808"))
        assertEquals(
            false,
            unsure("AD-HDFCBK-S", "AutoPay (E-mandate) Success!\nFor Netflix\nTxn Amt:INR649.00\nDt:05/11/2026\nVia:HDFC Bank CC 1234\nMandate ID: abc"),
        )
    }

    // ---- Spending alert levels ----

    @Test fun alertLevels() {
        val k = 1_000_00L // ₹1,000 in paise
        val levels = Alerts.normalizeLevels(listOf(50 * k, 20 * k, 30 * k, 20 * k, 0L, 70 * k))
        assertEquals(listOf(20 * k, 30 * k, 50 * k), levels) // sorted, no duplicates, no zero, max 3
        assertNull(Alerts.levelToFire(19 * k, levels, emptySet()))
        assertEquals(20 * k, Alerts.levelToFire(20 * k, levels, emptySet()))
        assertNull(Alerts.levelToFire(25 * k, levels, setOf(20 * k)))
        assertEquals(30 * k, Alerts.levelToFire(31 * k, levels, setOf(20 * k)))
        // Jumping past two levels at once announces only the highest.
        assertEquals(50 * k, Alerts.levelToFire(55 * k, levels, setOf(20 * k)))
        assertNull(Alerts.levelToFire(80 * k, levels, setOf(20 * k, 30 * k, 50 * k)))
        assertNull(Alerts.levelToFire(-5 * k, levels, emptySet()))
    }

    @Test fun periodLabelsForEmptyStarts() {
        val monday = LocalDate.of(2026, 11, 30)
        val week = Period.of(PeriodType.WEEK, monday)
        assertEquals("30 Nov – 6 Dec", week.dateRange(monday))
        assertEquals("Last week", week.previousLabel(monday))
        assertEquals("this week", week.nounPhrase(monday))
        val day = Period.of(PeriodType.DAY, monday)
        assertEquals("Mon, 30 Nov", day.dateRange(monday))
        assertEquals("Yesterday", day.previousLabel(monday))
        assertEquals("today", day.nounPhrase(monday))
        assertEquals("7 – 13 Dec", Period.of(PeriodType.WEEK, LocalDate.of(2026, 12, 9)).dateRange(LocalDate.of(2026, 12, 9)))
        assertEquals("October", Period.of(PeriodType.MONTH, monday).previousLabel(monday))
        assertNull(Period.of(PeriodType.MONTH, monday).dateRange(monday))
    }

    // ---- UPI / bank account payments ----

    private fun upi(sender: String, body: String): ParsedSms {
        val v = SmsParser.explain(sender, body)
        assertNotNull("Expected a bank payment, got: ${v.reason}", v.parsed)
        assertTrue(v.parsed!!.isBankAccount)
        return v.parsed!!
    }

    @Test fun hdfcUpiFormats() {
        val p = upi(
            "JX-HDFCBK-T",
            "Sent Rs.320.00\nFrom HDFC Bank A/C *9999\nTo ARJUN MEHTA\nOn 30/11/26\nRef 123456789012\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808\n",
        )
        assertEquals(SmsKind.SPEND, p.kind)
        assertEquals(32000L, p.amountPaise)
        assertEquals("HDFC Bank", p.bank)
        assertEquals("9999", p.cardLast4)
        assertEquals("Arjun Mehta", p.merchant)
        assertTrue(p.isUpi)

        val old = upi("AD-HDFCBK", "Amt Sent Rs.389.50 From HDFC Bank A/C *9999 To OLA STORES TECHNOLOGIES PRIVAT On 16-11 Ref 123456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808")
        assertEquals(38950L, old.amountPaise)
        assertEquals("Ola Stores Technologies", old.merchant)

        val mandate = upi("AD-HDFCBK-S", "UPI Mandate: Sent Rs.149.00 from HDFC Bank A/c 9999 To NETFLIX 15/10/26 Ref 123456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808")
        assertEquals(14900L, mandate.amountPaise)
        assertEquals("Netflix", mandate.merchant)
    }

    @Test fun otherBanksUpiFormats() {
        val sbi = upi("JD-SBIUPI", "Dear UPI user A/C X1234 debited by 500.0 on date 10Nov26 trf to RAMESH KUMAR Refno 123456789012. If not u? call 1800111109. -SBI")
        assertEquals(50000L, sbi.amountPaise)
        assertEquals("SBI", sbi.bank)
        assertEquals("Ramesh Kumar", sbi.merchant)

        val icici = upi("VM-ICICIT", "ICICI Bank Acct XX123 debited for Rs 500.00 on 10-Nov-26; ZOMATO credited. UPI:433512345678. Call 18002662 for dispute.")
        assertEquals(50000L, icici.amountPaise)
        assertEquals("Zomato", icici.merchant)

        val kotak = upi("BZ-KOTAKB", "Sent Rs.500.00 from Kotak Bank AC X1234 to shop.owner@ybl on 10-11-26.UPI Ref 433512345678. Not you, https://kotak.com/fraud")
        assertEquals("shop.owner@ybl", kotak.merchant)

        val axis = upi("AD-AXISBK", "INR 500.00 debited A/c no. XX1234 10-11-26, 12:00:00 UPI/P2M/433512345678/SWIGGY Not you? SMS BLOCKUPI Cust ID to 919951860002 Axis Bank")
        assertEquals(50000L, axis.amountPaise)
        assertEquals("Swiggy", axis.merchant)
    }

    @Test fun bankAccountMessagesThatAreNotSpending() {
        fun not(sender: String, body: String) = assertNull(body, SmsParser.parse(sender, body))
        // Paying the credit card bill is a bill payment, never a spend (the card purchases are already counted).
        for (body in listOf(
            "Sent Rs.18750.00 From HDFC Bank A/C x9999 To CRED On 05/12/24 Ref 123456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
            "Sent Rs.26400.00 From HDFC Bank A/C *9999 To CRED Club On 28/07/25 Ref 123456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808",
        )) {
            val p = SmsParser.parse("AD-HDFCBK", body)
            assertEquals(SmsKind.PAYMENT, p?.kind)
            assertTrue(p!!.isBankAccount)
        }
        // Bank transfer.
        not("CP-HDFCBK-S", "Amt Deducted! Rs.200000 from your HDFC Bank A/c XX9999 for NEFT transaction via HDFC Bank Online Banking Not you?Call 18002586161/SMS BLOCK OB to 7308080808")
        // Money in, balance and charges notices.
        not("JX-HDFCBK-S", "Credit Alert! Rs.10000.00 credited to HDFC Bank A/c XX9999 on 20-11-26 from VPA friend@okicici (UPI 111122223333)")
        not("VD-KVBANK", "KVB ALERT * INR 5,000.00 is the Balance in a/c ****7777 as of 01-NOV-2024 00:20:00 * Download KVB-DLite mobile app from https://x")
        not("VM-KVBANK", "Dear Customer,MAB Charges of Rs.500.00 is payable in your account xx7777 as of October 24. MAB charges will be recovered from the future credits .-KVB")
        // Not from a bank.
        not("AD-SWIGGY", "Rs. 250.00 debited from your Swiggy Money. View balance or get support at https://www.swiggy.com/my-account/swiggy-money")
        not("JX-HDFCBK-S", "UPI Biometric Authentication has been enabled on CredApp for A/c 9999. Use device biometrics for UPI payments.")
    }

    @Test fun paymentsToPeopleAreTransfers() {
        assertEquals(Category.TRANSFERS, Categorizer.categorizePayee("Kiran R"))
        assertEquals(Category.TRANSFERS, Categorizer.categorizePayee("Anil Kumar P S"))
        assertEquals(Category.SHOPPING, Categorizer.categorizePayee("Fossil Store Lulu Ekm"))
        assertEquals(Category.FUEL, Categorizer.categorizePayee("Vellaringattu Energy Hub"))
        assertEquals(Category.OTHERS, Categorizer.categorizePayee("Sri SP Enterprises"))
        assertEquals(Category.OTHERS, Categorizer.categorizePayee("malnad.dew@okaxis"))
        assertEquals(Category.ENTERTAINMENT, Categorizer.categorizePayee("Netflix"))
        assertEquals(Category.BILLS, Categorizer.categorizePayee("Asianet Fiber Brim"))
    }

    @Test fun rent() {
        assertEquals(Category.RENT, Categorizer.categorize("House Rent Nov"))
        assertEquals(Category.RENT, Categorizer.categorize("NoBroker Technologies"))
        assertEquals(Category.RENT, Categorizer.categorize("CRED RentPay"))
        assertEquals(Category.RENT, Categorizer.categorizePayee("Rent for flat 2B"))
        // "rent" inside another word isn't rent.
        assertEquals(Category.OTHERS, Categorizer.categorize("Parent Teacher Assoc"))
        assertEquals(Category.BILLS, Categorizer.categorize("Rentomojo"))
        // Paying a person stays a transfer until the user picks Rent (and "Always use Rent for …").
        assertEquals(Category.TRANSFERS, Categorizer.categorizePayee("Ramesh Kumar"))
    }

    // ---- Helpers ----

    @Test fun categorizer() {
        assertEquals(Category.FOOD, Categorizer.categorize("Swiggy"))
        assertEquals(Category.TRAVEL, Categorizer.categorize("Uber India"))
        assertEquals(Category.SHOPPING, Categorizer.categorize("Amazon Pay India"))
        assertEquals(Category.ENTERTAINMENT, Categorizer.categorize("Amazon Prime"))
        assertEquals(Category.FUEL, Categorizer.categorize("HP Fuel Station"))
        assertEquals(Category.OTHERS, Categorizer.categorize("Coca Cola Premium"))
    }

    @Test fun money() {
        assertEquals(12000050L, Money.parseToPaise("1,20,000.50"))
        assertEquals("₹1,23,45,678", Money.format(1234567800L))
        assertEquals("₹450.50", Money.format(45050L, showPaise = true))
        assertEquals("₹12.5K", Money.compact(1250000L))
        assertEquals("₹1.2L", Money.compact(12000000L))
        assertEquals("₹950", Money.compact(95000L))
    }

    @Test fun periods() {
        val week = Period.of(PeriodType.WEEK, LocalDate.of(2026, 12, 2))
        assertEquals(LocalDate.of(2026, 11, 30), week.start)
        val month = Period.of(PeriodType.MONTH, LocalDate.of(2026, 11, 15))
        assertEquals("November 2026", month.title(LocalDate.of(2026, 11, 30)))
        assertEquals(30, month.bucketCount())
        assertEquals(LocalDate.of(2026, 10, 1), month.previous().start)
        assertEquals(30, month.elapsedDays(LocalDate.of(2026, 11, 30)))
    }

    @Test fun cardMath() {
        assertEquals(LocalDate.of(2026, 11, 21), CardMath.cycleStart(20, LocalDate.of(2026, 11, 30)))
        assertEquals(LocalDate.of(2026, 12, 10), CardMath.nextDueFromDay(10, LocalDate.of(2026, 11, 30)))
        assertEquals(LocalDate.of(2027, 2, 28), CardMath.nextDueFromDay(31, LocalDate.of(2027, 2, 1)))
    }

    @Test fun alerts() {
        assertEquals(80, Alerts.thresholdToFire(80, 100, listOf(80, 100), emptySet()))
        assertEquals(100, Alerts.thresholdToFire(120, 100, listOf(80, 100), setOf(80)))
        assertNull(Alerts.thresholdToFire(85, 100, listOf(80, 100), setOf(80)))
        assertNull(Alerts.thresholdToFire(50, 100, listOf(80, 100), emptySet()))
    }
}
