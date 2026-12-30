# Kilometrina 1.1.15

## Nova oblika Excela

Mesečni Excel ima spet vseh 16 stolpcev tabele CSV v istem vrstnem redu. Odhod, postanki in prihod so ločeni, prav tako vozilo in registrska oznaka. Nad tabelo so mesec, voznik, podjetje in vozila, v zadnji vrstici pa je seštevek.

Oblika je zadržana: temno modri naslov in imena stolpcev, tanke vodoravne črte in svetla podlaga pri glavi in seštevku. Vožnja brez parkirnine ali cestnine ima v stolpcu črtico, vrednost v celici pa je 0. Tabela se natisne ležeče v širini ene strani A4.

Ista tabela je priponka v »Pripravi e-pošto (PDF + Excel)«. PDF, CSV, paket ZIP, obračun in GPS beleženje so enaki kot v 1.1.14.

## Nadgradnja

Različica 1.1.15 ima kodo 125. Identiteta aplikacije, podatkovna baza Room in format varnostne kopije JSON v7 ostajajo enaki kot v 1.1.14. Pred posodobitvijo zaključi vožnjo in v »Podatkih« izvozi varnostno kopijo. Podpisano različico 1.1.14 posodobi neposredno z namestitvijo novega APK-ja. Običajna posodobitev ohrani podatke. Obnovitev iz kopije zamenja trenutno stanje.

## Preizkus izdaje

Uspelo je vseh 67 testov JVM. Lint je sporočil 0 napak in 25 opozoril.

Po namestitvi podpisanega APK-ja čez podpisano različico 1.1.14 na emulatorju je ostalo vseh 22 testnih voženj, 5 priljubljenih lokacij in 2 prilogi, decembrski znesek pa je ostal 312,85 €. Excel, shranjen iz podpisane različice, se je pri vseh 10 decembrskih vožnjah ujemal s tabelo CSV iz iste aplikacije. V Excelu se je odprl brez odrezanega besedila in na eni strani. Testi Android niso bili ponovljeni, priponka v e-pošti pa ni bila posebej preizkušena. Preizkus ni vključeval fizičnega telefona.
