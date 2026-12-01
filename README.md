# Spent Tracker

An Android app that tracks your spending automatically by reading your bank's SMS alerts: credit cards, debit cards,
and UPI / QR payments from your bank account.

**Everything stays on your phone.** The app has no internet permission, so it cannot upload or share anything.

## Features

- **Dashboard**: what you spent today, this week, month or year, with back / forward through past periods. Filter by
  *All*, *Credit cards*, *UPI & bank*, or a single card. Comparison with the previous period, spending trend chart,
  categories ("Where your money went"), top merchants and recent spends. Tap the total, a category or *See all* to open
  those exact transactions.
- **Automatic tracking** of card spends, refunds, bill payments and statements from bank SMS as they arrive.
  Works with common HDFC, ICICI, SBI Card, Axis, Kotak, IDFC FIRST, Amex and other formats, RuPay credit cards on UPI,
  and UPI / bank-account payments ("Sent Rs.… From … A/C … To …").
- **Card bill payments are never counted as spending**, so purchases aren't counted twice. They're shown separately.
- **Don't count**: leave out rent, money sent to family and so on. Each one is listed in red on the dashboard by its
  note (e.g. "Rent −₹14,500"), with the total. A *Show all spending* switch adds them back into the totals (limits and
  alerts still leave them out).
- **Categories** including Rent, picked automatically from the merchant and changeable, optionally for every payment
  to the same person.
- **Activity**: search, filter by date (day, week, month, year), payment method, type and category, largest first.
  Edit any transaction, add ones the SMS missed, or mark one *Don't count* (e.g. rent), optionally for that person
  every time.
- **Cards**: credit cards in red, debit cards and UPI accounts in green. Total credit limit, used and available.
  The available limit comes from the bank's latest SMS and is kept up to date as you spend.
- **Spending limits**: monthly, per card and per category, with alerts at 80% (adjustable) and 100%.
- **Spending alerts**: up to three levels, e.g. ₹20,000 / ₹30,000 / ₹50,000, each notifying once a month.
- **Bill reminders** from statement SMS, which stop once you've paid.
- **Notifications screen** for SMS the app couldn't understand, and errors, each with a *Copy* button for reporting.
- **Export to Excel**: the transactions shown in Activity, as a CSV file for Excel or Google Sheets. Save it or share it.
- **Backup & restore**: everything (transactions, notes, cards, limits, alerts, settings) in one password-protected
  file (AES-256), to move to a new phone or keep after reinstalling. Save it anywhere, e.g. Google Drive.
- **SMS tester** in Settings: paste any bank SMS to see what the app reads from it, or why it skips it.
- Ignores OTPs, promotions, EMI and loan offers, bill reminders, declined transactions and messages from phone numbers.

## Install

Requires Android 8.0 or newer.

1. Download the latest `SpentTracker-vX.Y.apk` from the
   [Releases page](https://github.com/mohanewar/spent_tracker/releases).
2. Open the downloaded file and tap **Install**.
3. Open Spent Tracker and tap **Allow SMS & notifications**. It then offers to import your last 6 months of bank SMS.

### If you see "App blocked to protect your device"

Google Play Protect blocks apps that ask for SMS access when they're installed from outside the Play Store. To install:

1. Open the **Play Store** → your profile picture → **Play Protect** → ⚙️ settings.
2. Turn off **Scan apps with Play Protect**.
3. Install the APK.
4. Turn **Scan apps with Play Protect** back on.

If Android then says **"Restricted setting"** when you allow SMS access: open **Settings → Apps → Spent Tracker →
⋮ (top right) → Allow restricted settings**, then allow SMS again.

On Xiaomi, Oppo, Vivo and Realme phones, also turn on *Autostart* and turn off battery optimisation for Spent Tracker,
otherwise SMS can be missed while the app is closed. (Pulling down to refresh, or just opening the app, catches up.)

## Privacy

- No internet permission: nothing is ever sent anywhere.
- Only bank and card alerts are kept. OTPs and personal messages are ignored.
- Data is stored only on your phone, is excluded from cloud backup and phone-to-phone transfer, and is hidden from
  screenshots and the recent-apps screen (you can turn that off in *Settings → Security*).
- Backups are encrypted with your password and can't be opened without it. Exports are readable by anyone you give
  them to, so the app warns before sharing; they never include the SMS text.

## Build from source

You need Android Studio (or JDK 17 / 21 and the Android SDK).

```bash
git clone https://github.com/mohanewar/spent_tracker.git
cd spent_tracker
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew test               # SMS parser and dashboard tests
```

Release builds are shrunk and obfuscated with R8. To sign them, create your own key and a `keystore.properties` file in
the project root (both are git-ignored and must never be committed):

```properties
storeFile=/path/to/your-release-key.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Then run `./gradlew assembleRelease`. Without `keystore.properties`, the release APK is built unsigned.

### If an SMS isn't recognised

Paste it into *Settings → Test the SMS reader* to see why. To add support, put the message (with account and card
numbers changed) into `app/src/test/java/com/cardtrack/sms/SmsParserTest.kt` and adjust `SmsParser.kt` until the test
passes.

### Project layout

```
app/src/main/java/com/cardtrack/
  sms/SmsParser.kt      SMS → spend / refund / bill payment / statement (pure Kotlin, unit tested)
  sms/SmsReceiver.kt    receives incoming SMS
  data/                 Room database, settings, Repository (reading SMS, alerts, refresh)
  domain/               money formatting, categories, periods, billing-cycle maths
  notify/               notifications, bill / limit checks and background refresh (WorkManager)
  ui/                   dashboard, activity, cards, limits, notifications, settings
```

## Developer

Developed by **Mohan Eswar** · defjammohan@gmail.com
