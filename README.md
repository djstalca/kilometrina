# Kilometrina

Native Android aplikacija za beleženje službenih voženj, dejansko GPS kilometrino, stroške in poročila.

## Kilometrina 1.1.16

- takojšen začetek vožnje tudi v garaži in samodejno merjenje razdalje od prve zanesljive lokacije GPS,
- foreground location service z vidnim obvestilom tudi pri ugasnjenem zaslonu,
- GPS diagnostika in filtriranje slabih/skokovitih meritev,
- ročni vnos in popravljanje voženj v večjem mobilnem urejevalniku,
- ločen namen poti in opis vožnje,
- več postankov oziroma relacij z urejanjem vrstnega reda,
- samodejna zaznava daljših postankov iz GPS trase in sestava relacije,
- po samodejno zaznanem postanku se relacija prikaže za Potrdi/Uredi,
- samodejno poimenovanje shranjenih lokacij po GPS območju; Prodent je prednastavljen kot Zvezna ulica 2A, Ljubljana,
- po službeni vožnji vprašanje za točke zunaj shranjenih lokacij in predlogi ordinacij iz vgrajenega seznama (NIJZ, AJPES, GURS), brez interneta,
- predlogi lokacij samo pri aktivnem polju, brez surovih GPS koordinat med običajnimi predlogi,
- recovery nedokončane vožnje,
- priljubljene lokacije in pametno prepoznavanje shranjenih ciljev,
- opcijska zaznava verjetne vožnje (privzeto izključena; vožnje nikoli ne začne samodejno),
- več vozil z zgodovinskim snapshotom vozila na posamezni vožnji,
- parkirnine in cestnine,
- službene in zasebne vožnje; zasebne se ne vštevajo v obračun,
- priloge računov (slike/PDF) povezane z vožnjo,
- »Pripravi e-pošto (PDF + Excel)« z dvema ločenima priponkama, zadevo in besedilom za izbrani mesec,
- ločeni izvozi PDF, Excel (.xlsx) in CSV ter možnost »Shrani paket ZIP« za PDF, CSV in priloge,
- home-screen widget in Quick Settings ploščica za hitri začetek/konec,
- ocena kakovosti GPS zapisa po zaključeni vožnji,
- opcijski lokalni predlog namena iz Android koledarja (privzeto izključen),
- mesečni PDF v kompaktnem pokončnem A4 formatu in CSV obračuni brez prikaza interne postavke €/km; parkirnina in cestnina sta označeni ločeno,
- letna statistika, top relacije in pregled po vozilih,
- lokalni prikaz shranjene GPS trase,
- varnostna kopija JSON v7 s podporo za stare kopije v1–v6, predogledom in možnostjo povrnitve prejšnjega stanja,
- prenos velikih prilog in GPS-točk po delih ter podpora za Android Auto Backup in prenos na novo napravo,
- modri videz s ploščicami v svetli in temni temi (Material 3) ter štirje zavihki: Domov, Vožnje, Poročila in Več,
- lokalna obdelava brez uporabniškega računa, oglasov ali analitičnega SDK-ja.

## Stack

- Kotlin 2.3.21
- Android Gradle Plugin 9.4.0
- Gradle 9.6.0
- Jetpack Compose BOM 2026.08.00
- Material 3
- Room 2.8.4
- DataStore Preferences 1.2.0
- Google Play services Location 21.4.0
- compileSdk 37 / targetSdk 36 / minSdk 26
- Java/Kotlin bytecode 17

## Razvoj in preverjanje

Za realen test kilometrine uporabi fizični telefon z natančno lokacijo. Aplikacija ne zahteva `ACCESS_BACKGROUND_LOCATION`: uporabnik začne vožnjo na vidnem zaslonu, nato sledenje teče kot `location` foreground service z vidnim obvestilom.

GitHub Actions ob vsakem pushu na `main` in `feature/**` preveri:

- debug APK,
- JVM unit teste,
- Android lint,
- optimiziran release AAB z R8 in resource shrinkingom.

## Release signing

Zasebni signing/upload key se ne hrani v repozitoriju. Workflow **Build signed release** uporablja samo GitHub Secrets:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Ko so secrets nastavljeni, ročni workflow izdela in preveri podpisana `app-release.apk` in `app-release.aab` ter shrani R8 `mapping.txt`.

## Play Store

Priprava za Play Store je v mapi `play-store/`:

- slovenski listing,
- Data Safety delovni list,
- foreground-service/location deklaracija in scenarij za demo video,
- release checklist in načrt screenshotov.

Politika zasebnosti je v [PRIVACY_POLICY.md](PRIVACY_POLICY.md).

## Zasebnost

GPS točke, relacije, vozila, stroški, priloge, nastavitve in opcijski koledarski predlogi se obdelujejo lokalno. Aplikacija nima lastnega strežnika, oglasov, analitike ali uporabniškega računa. Uporabnik lahko sam ustvari JSON backup; Android Auto Backup/device transfer sta podprta kot sistemski funkciji.
