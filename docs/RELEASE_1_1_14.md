# Kilometrina 1.1.14

## Nov videz

Aplikacija ima modri videz s ploščicami v svetli in temni temi. Barve so stalne in ne sledijo več ozadju telefona. Modri so tudi ikona, začetni zaslon in gradnik.

Na zaslonu »Domov« velika ploščica začne vožnjo. V njej izbereš namen in vozilo. Pod njo so znesek in kilometri tekočega meseca, zadnja vožnja z izrisano traso GPS ter bližnjici »Pripravi obračun« in »Dodaj strošek«.

Spodnji meni ima štiri zavihke: Domov, Vožnje, Poročila in Več. »Nastavitve« in »Podatki« sta pod »Več«. Pri nedokončani vožnji je gumb »Nadaljuj sledenje« prvi.

Obračun, GPS beleženje, izvozi in vsebina poročil so enaki kot v 1.1.13.

## Nadgradnja

Različica 1.1.14 ima kodo 124. Identiteta aplikacije, podatkovna baza Room in format varnostne kopije JSON v7 ostajajo enaki kot v 1.1.13. Pred posodobitvijo zaključi vožnjo in v »Podatkih« izvozi varnostno kopijo. Podpisano različico 1.1.13 posodobi neposredno z namestitvijo novega APK-ja. Običajna posodobitev ohrani podatke. Obnovitev iz kopije zamenja trenutno stanje.

## Preizkus izdaje

Uspelo je vseh 67 testov JVM in 18 testov Android za prizadete zaslone. Lint je sporočil 0 napak in 25 opozoril.

Po namestitvi podpisanega APK-ja čez podpisano različico 1.1.13 na emulatorju je ostalo vseh 21 testnih voženj, 5 priljubljenih lokacij in 2 prilogi, decembrski znesek pa je ostal 312,85 €. V podpisani različici so delovali izbira namena, začetek in konec vožnje ter izvoz PDF. Temna tema, povečana pisava in gradnik so bili pregledani v razvojni različici. Preizkus ni vključeval fizičnega telefona.
