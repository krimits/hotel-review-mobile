# Hotel Pulse — Native Android App (V3: k-NN Recommender + Multi-Property + PDF/Excel)

Native Android υλοποίηση του **HostPulse / Hotel Pulse** (Kotlin, Jetpack Compose, Material 3) με **ενσωματωμένο μοντέλο k-NN (`K=25`)** εκπαιδευμένο σε 8.000 από τις 10.000 συνθετικές αποφάσεις (οι άλλες 2.000 κρατήθηκαν για την τελική μέτρηση) ([`../ml/REPORT.md`](../ml/REPORT.md)). Υποστηρίζει τόσο **άμεση offline δοκιμή (`Demo Mode`) χωρίς ρύθμιση Firebase** όσο και προαιρετική **λειτουργία Cloud** (Google Sign-In, Cloud Firestore, Firebase AI Logic με Gemini).

> **Πρώτη φορά εδώ;** Ο [οδηγός χρήσης με εικόνες](TUTORIAL.md) εξηγεί το app βήμα-βήμα, σε περίπου 5 λεπτά.

## Τι περιλαμβάνει (5 καρτέλες + Multi-Property Header)

- **Οδηγός Πρώτης Χρήσης 4 Βημάτων (`WelcomeTutorialSheet`, `MainActivity.kt`)**: Εμφανίζεται αυτόματα στο πρώτο άνοιγμα (και ανοίγει ξανά από το κουμπί **`?`** στην κορυφή) εξηγώντας συνοπτικά τι κάνει κάθε καρτέλα και πού βρίσκονται τα εργαλεία (αποθήκευση κατάστασης ανά χρήστη στο `OperationalStateStore`, ανεξάρτητα από επαναφορά Demo δεδομένων).
- **Επιλογέας Καταλύματος & Κέντρο Ειδοποιήσεων (`MainActivity.kt`)**: Μόνιμη μπάρα στην κορυφή για εναλλαγή ανάμεσα σε «Όλα τα καταλύματα (10)» ή μεμονωμένο ελληνικό κατάλυμα (`HotelProperty.CATALOG`), κουμπί καμπάνας με live `Badge` ενεργών alerts και modal **Κέντρο Κρίσιμων Ειδοποιήσεων** με **ζωντανούς διακόπτες κατηγοριών** (`Εκπρόθεσμες SLA`, `Χαμηλές βαθμολογίες`, `Επείγοντα χωρίς ανάθεση`), ρυθμιζόμενο όριο χαμηλής βαθμολογίας (`≤ 3.5 / 4.5 / 5.5`), SLA (`24ω / 48ω / 72ω`), σίγαση/επαναφορά και deep-link προς την κριτική ή την ανάθεση, καθώς και adaptive πλοήγηση (`NavigationBar` σε κινητά, `NavigationRail` σε tablets `>= 600.dp`).
- **Σήμερα (`DashboardScreen.kt`)**: Banner ενεργών κρίσιμων ειδοποιήσεων, 4 KPI κάρτες, προεπισκόπηση Ημερήσιου Πλάνου Ενεργειών (`έως 3/3`), κορυφαία επαναλαμβανόμενα μοτίβα, διάγραμμα κατανομής συναισθήματος (Donut Canvas), triage ανά τμήμα ξενοδοχείου, επείγουσες κριτικές με συνοπτική ένδειξη επόμενου βήματος και μόνιμη αποθήκευση στοιχείων ξενοδοχείου (και σε `Demo Mode`).
- **Κριτικές (`ReviewsScreen.kt`, `HostPulseEngine.kt`, `HotelAiService.kt`)**:
  - **Αναβαθμισμένη αναζήτηση** χωρίς διάκριση τόνων σε κείμενο, πελάτη, **περιοχή/τοποθεσία καταλύματος** (π.χ. `Μύκονος`, `Χανιά`, `Αθήνα`), **πηγή** (`Booking.com`, `TripAdvisor`, `Google Reviews`) και **τμήμα/θέμα**, συνοδευόμενη από γρήγορα chips προτάσεων (`SuggestionChip`) και ευδιάκριτο **Banner Ενεργού Φίλτρου** με εκκαθάριση 1-κλικ.
  - Καθαρές κάρτες κριτικών με ενιαίο chip επόμενου βήματος (`Βήμα 1: Επιβεβαίωση`, `Βήμα 2: Προς ανάθεση`, `Ανατέθηκε`, `Σε εξέλιξη`, `✓ Ολοκληρώθηκε`) και ενσωματωμένο οδηγό **«Πορεία Επίλυσης (3 Βήματα)»** (`① Επιβεβαίωση ανάλυσης`, `② Ανάθεση & ολοκλήρωση εργασίας`, `③ Απάντηση στον επισκέπτη`) στο φύλλο λεπτομερειών.
  - Προσθήκη νέας κριτικής (Ελληνικά/Αγγλικά) με 4 γρήγορα δείγματα δοκιμής, ζωντανή προεπισκόπηση διαλογής και **αυτόματο fallback σε τοπική διαλογή (`HostPulseEngine`)** αν το Cloud AI (`gemini-2.5-flash`) δεν είναι διαθέσιμο, ώστε να μη χάνεται καμία κριτική.
  - Υποχρεωτική ανθρώπινη **«Επιβεβαίωση ανάλυσης»** πριν την ανάθεση εργασιών, ξεχωριστή **αποθήκευση απάντησης** (ζεστό / επίσημο ύφος), αντιγραφή στο πρόχειρο, σήμανση τακτοποίησης και διαγραφή με επιβεβαίωση.
- **Ενέργειες (`ActionsScreen.kt`, `KnnRecommender.kt`)**:
  - **Ενσωματωμένο μοντέλο k-NN (`assets/knn_model.json`)**: pure-Kotlin υλοποίηση σε ακέραια εξηκοστά (`UNIT = 60`), byte-identical με Python & Web (`50 golden cases` στο `ExampleRobolectricTest.kt`). Επιστρέφει έως **5 εναλλακτικές προτάσεις** με `% match`, κουμπί **«Δεν ταιριάζει»** (+ αναίρεση), επιλογή προτίμησης υπευθύνου (**Γρήγορα / Οικονομικά / Μόνιμα**), toggle **«Επισκέπτης ακόμη στο κατάλυμα»** (σε Νέα Κριτική & Λεπτομέρειες), online voting ιδίων αποφάσεων και επεξήγηση γειτόνων.
  - Βαθμολόγηση προτεραιότητας **Σοβαρότητα × Συχνότητα 30 ημερών + Πρόσφατη εμφάνιση** με ρυθμιζόμενα βάρη (`1–5`) και **άπληστο Ημερήσιο Πλάνο** έως 3 παρεμβάσεων (αντικαθιστά αυτόματα την 1η επιλογή με επόμενη πιθανή ≥50% αν δεν χωράει στον χρόνο/προϋπολογισμό).
  - Καρτέλα Αναθέσεων με αυστηρές μεταβάσεις (`Ανατέθηκε → Σε εξέλιξη → Ολοκληρώθηκε`), ένδειξη **Εκπρόθεσμη · Xω** όταν ξεπεραστεί το όριο SLA, και **εσωτερικές σημειώσεις μεταξύ τμημάτων** (`Συντήρηση → Υποδοχή`, `Υποδοχή → Καθαριότητα` κ.λπ.) με inline composer και μόνιμη αποθήκευση στο `OperationalStateStore`.
- **Μοτίβα (`PatternsScreen.kt`)**: Εντοπισμός επαναλαμβανόμενων αρνητικών θεμάτων σε παράθυρα `7 / 14 / 30 / 60` ημερών με φίλτρο πηγής, σύγκριση με το προηγούμενο ίσο διάστημα (`μ.π.`), ένδειξη μικρού δείγματος (`< 5` αναφορές) και προβολή ακριβών αποσπασμάτων ανά κατάλυμα.
- **Αναφορές PDF & Excel (`ReportsStudioScreen.kt`, `PdfReportGenerator.kt`, `ExcelReportGenerator.kt`, `ReportShareHelper.kt`)**:
  - Φίλτρα περιόδου (`7/14/30/60/90` ημέρες, Όλες, Custom `DateRangePicker`), συναισθήματος, τμημάτων, εκκρεμών, συμπερίληψης Μοτίβων/Ενεργειών και Επιτελικής Σύνοψης.
  - Πολυσέλιδο διανυσματικό A4 **PDF** (Σελ. 1 KPIs & γραφήματα, Σελ. 2 Επαναλαμβανόμενα Μοτίβα & Προτεραιοποιημένες Ενέργειες, Σελ. 3+ Αναλυτικός πίνακας κριτικών) με ενσωματωμένες ελληνικές γραμματοσειρές (`Manrope`, `IBM Plex Sans`) και εντός-εφαρμογής προεπισκόπηση με zoom.
  - Αρχείο **Excel (`.xlsx`)** 3 φύλλων (`Συνοπτικά KPIs`, `Μοτίβα & Ενέργειες`, `Αναλυτικές Κριτικές`) χωρίς εξωτερικές βιβλιοθήκες, με προστασία από formula injection και έγκυρο XML 1.0 escaping.
  - Αποθήκευση στη συσκευή (Storage Access Framework) και διαμοιρασμός στην ομάδα μέσω Android Share Sheet (`FileProvider`).
- **Έλεγχοι (`ExampleRobolectricTest.kt` & `firestore.test.js`)**:
  - Robolectric unit tests για τη διαλογή 4 κατηγοριών (συμπεριλαμβανομένων guards για ελληνικά false positives και αναβάθμισης σοβαρότητας `severity = 3`), αναζήτηση περιοχής/πηγής (`Μύκονος`), κανόνες ειδοποιήσεων, `OperationalStateStore`, greedy daily plan, human confirmation gate, επαναλαμβανόμενα μοτίβα και παραγωγή/ασφάλεια PDF/XLSX.
  - Firestore security rules unit tests (`firestore.test.js` + `firestore.rules`).

## Άμεση λήψη Android APK (1-Click)

- **Απευθείας λήψη τελευταίου APK:** https://github.com/krimits/hotel-review-mobile/releases/latest/download/hotel-pulse-debug.apk
- **Σελίδα εκδόσεων (GitHub Releases):** https://github.com/krimits/hotel-review-mobile/releases/latest
- Κατέβασε το `hotel-pulse-debug.apk` για απευθείας εγκατάσταση σε Android συσκευή/Emulator (offline Demo Mode, χωρίς Firebase) ή ανέβασέ το στο [Appetize.io](https://appetize.io) για εκτέλεση μέσα από browser.

## Προεπισκόπηση στο Google AI Studio

Μπορείς να δεις το Android project απευθείας στο AI Studio:
https://ai.studio/apps/3592ba1c-ae80-43cb-84cd-09e1773e5dbd

## Τοπική εκτέλεση σε Android Studio

**Προαπαιτούμενα:** Android Studio (Meerkat ή νεότερο) με Android SDK 36.

1. Άνοιξε τον φάκελο `android-app/` από το Android Studio (**File → Open**).
2. Το `app/build.gradle.kts` ελέγχει αυτόματα αν υπάρχει `debug.keystore` πριν εφαρμόσει custom `debugConfig`, ώστε το debug build να λειτουργεί τοπικά χωρίς χειροκίνητη επεξεργασία.
3. **Άμεση δοκιμή χωρίς Firebase (προτείνεται για αξιολόγηση):**
   - Όταν λείπει το `app/google-services.json`, η εφαρμογή μπαίνει **αυτόματα σε offline Demo Mode** (bypass της οθόνης Google Sign-In) με 10 καταλύματα, 24 κριτικές, το ενσωματωμένο k-NN μοντέλο, Μοτίβα, PDF & Excel 100% τοπικά. (Αν προσθέσεις `google-services.json`, εμφανίζεται κανονικά η οθόνη επιλογής Google Sign-In / «Δοκιμή Demo».)
4. **Προαιρετική σύνδεση με δικό σου Firebase project (Cloud Mode — Auth + Firestore + Firebase AI Logic):**
   - Αντέγραψε το `app/google-services.example.json` σε `app/google-services.json` και αντικατάστησε τα στοιχεία με αυτά του δικού σου Firebase project (το `app/google-services.json` εξαιρείται από το git για λόγους ασφαλείας).
   - Πρόσθεσε το SHA-1 του τοπικού σου debug keystore στο Firebase Console για να λειτουργεί το Google Sign-In (`CredentialManager`).
   - Ενεργοποίησε Google Sign-In, Cloud Firestore (`firestore.rules`) και Firebase AI Logic. Το Firebase AI Logic χρησιμοποιεί App Check attestation — **δεν** απαιτείται client-side `GEMINI_API_KEY` στο `.env`.

## Σημειώσεις αρχιτεκτονικής & Γνωστά Ζητήματα

- Οι κριτικές και το προφίλ ξενοδοχείου συγχρονίζονται στο Cloud Firestore (`/users/{userId}/reviews/{reviewId}`), ενώ το επιχειρησιακό workflow state (`reviewPropertyMap`, `guestPresentMap`, `managerGoal`, `decisions`, `checkedReviewIds`, `assignedTasks`, σημειώσεις, βάρη, όρια, alert rules και `welcome_guide_seen`) αποθηκεύεται τοπικά ανά χρήστη στο `OperationalStateStore` (`SharedPreferences`) ώστε να παραμένει αμετάβλητο το αυστηρό schema των `firestore.rules`.
- Ο διακόπτης `includePatternsAndActions = false` στις Αναφορές αφαιρεί πλέον πλήρως τόσο τη Σελίδα 2 του PDF όσο και το Φύλλο 2 του Excel (συμπεριλαμβανομένων των ανατεθειμένων εργασιών).
- Για τα τεκμηριωμένα περιορισμένα/άλυτα ζητήματα (Step 4) δες το [`../README.md`](../README.md#γνωστά-περιορισμένα--άλυτα-ζητήματα-step-4).
- Για μελλοντική επέκταση προβλέπεται multi-device συγχρονισμός εργασιών και σύνδεση με το API του `hotel-review-nlp` (βλ. [`../API_INTEGRATION.md`](../API_INTEGRATION.md)).

> **Σημείωση για γρήγορη αξιολόγηση χωρίς Android Studio:** Στο root του αποθετηρίου υπάρχει το διαδραστικό **Web Mockup V2** (`../index.html`) που ανοίγει με διπλό κλικ σε οποιονδήποτε browser χωρίς εγκατάσταση ή σύνδεση, περιλαμβάνοντας τόσο το σύστημα συστάσεων ενεργειών (σοβαρότητα × συχνότητα) όσο και την εξαγωγή αναφορών PDF & Excel (`.xlsx`).
