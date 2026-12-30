# Kilometrina 1.1.16

## Vprašanje za neznane lokacije

Po končani službeni vožnji aplikacija na začetnem zaslonu vpraša »Katera ordinacija je to?« za začetek, postanek ali konec, ki ni v območju nobene shranjene lokacije. Ime se vpiše v to vožnjo in v druge vožnje, ki čakajo na isto točko, lokacija pa se shrani, da jo aplikacija naslednjič prepozna sama. Točko lahko dodaš tudi k obstoječi lokaciji, na primer drugo parkirišče iste ordinacije. Besedila, ki si ga v vožnji že popravil, odgovor ne prepiše.

Vprašanje lahko preskočiš ali izbereš »Za to lokacijo ne sprašuj več«. Utišane lokacije znova vključiš v nastavitvah pri priljubljenih lokacijah. Zasebne vožnje ne sprožijo vprašanja, prav tako ne vožnje, zaključene pred posodobitvijo.

## Predlogi ordinacij

Aplikacija vsebuje seznam 1.302 zobozdravstvenih lokacij v Sloveniji. Ob vprašanju pokaže ordinacije do enega kilometra od točke, najbližje najprej. Kadar je na naslovu ali v krogu 100 metrov samo ena, je njeno ime že vpisano in ga samo potrdiš. Isti seznam predlaga ordinacije pri ročnem vnosu lokacij vožnje in pri »Dodaj lokacijo«.

Seznam deluje brez interneta in točke ne pošilja nikamor. Koordinate ima 1.279 lokacij; preostalih 23 aplikacija predlaga po naslovu ali iskanju. Viri so NIJZ (RIZDDZ), AJPES (PRS, CC BY 4.0) in Geodetska uprava RS (Register naslovov, CC BY 4.0), stanje 30. 12. 2026. Imena in naslovi so prilagojeni za branje. Seznam se pripravi z `tools/build-clinic-list.js`.

## Nadgradnja

Različica 1.1.16 ima kodo 126. Identiteta aplikacije in podatkovna baza Room ostajata enaki kot v 1.1.15. Varnostna kopija ostaja JSON v7; lokacija ima lahko v njej še neobvezne dodatne točke, ki jih starejša različica spregleda. Pred posodobitvijo zaključi vožnjo in v »Podatkih« izvozi varnostno kopijo. Podpisano različico 1.1.15 posodobi neposredno z namestitvijo novega APK-ja. Običajna posodobitev ohrani podatke. Obnovitev iz kopije zamenja trenutno stanje.

## Preizkus izdaje

Uspelo je vseh 80 testov JVM in 12 testov Android na emulatorju (neznane lokacije, potek na začetnem zaslonu, začetek v garaži). Lint je sporočil 0 napak in 25 opozoril.

Po namestitvi podpisanega APK-ja čez podpisano različico 1.1.15 na emulatorju je ostalo vseh 22 testnih voženj, 5 priljubljenih lokacij in 2 prilogi, decembrski znesek pa je ostal 312,85 €. V podpisani različici je simulirana vožnja GPS, končana 16 metrov od ordinacije, sprožila vprašanje z že vpisanim pravim imenom; po potrditvi je bilo ime v relaciji. Emulator ne vrača naslovov, zato so bili predlogi po naslovu preizkušeni s pripravljenimi naslovi. Preizkus ni vključeval fizičnega telefona; ujemanje z naslovi, ki jih vrne telefon, še ni potrjeno.
