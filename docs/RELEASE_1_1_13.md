# Kilometrina 1.1.13

## Začetek vožnje v garaži

Gumb »Začni vožnjo«, gradnik in hitra ploščica zabeležijo čas začetka tudi brez trenutnega signala. Na telefonu morata biti vklopljena lokacija in dovoljenje za natančno lokacijo. Aplikacija do prve zanesljive meritve kaže »Čakam na signal GPS«. Čakanje se ohrani tudi po prekinitvi aplikacije.

Prva sveža meritev z navedeno natančnostjo do 50 m določi odhod. Aplikacija začne pri 0 km in šteje šele odseke med veljavnimi meritvami. Razdaljo v garaži lahko po zaključku dopolniš ročno. Če zaključiš pred prvo meritvijo, se ohranijo čas, opis, vozilo, vrsta vožnje in stroški. V podrobnostih je opozorilo o manjkajočih lokacijah.

## Mesečni obračun

V »Poročilih« izberi mesec in pritisni »Pripravi e-pošto (PDF + Excel)«. V e-poštni aplikaciji se odpre sporočilo z zadevo in besedilom za izbrani mesec. Sam izbereš prejemnika in pošlješ sporočilo.

Priponki sta mesečni PDF in Excelov zvezek z enim listom »Vožnje«. Vsebujeta samo zaključene službene vožnje izbranega meseca. Datoteke računov se ne pripnejo. Z gumbom »Shrani paket ZIP« lahko posebej shraniš paket z računi. Ločeno lahko shraniš tudi PDF, XLSX ali CSV.

## Nadgradnja

Različica 1.1.13 ima kodo 123. Identiteta aplikacije, podatkovna baza Room in format varnostne kopije JSON v7 ostajajo enaki kot v 1.1.12. Pred posodobitvijo zaključi vožnjo in v »Podatkih« izvozi varnostno kopijo. Podpisano različico 1.1.12 posodobi neposredno z namestitvijo novega APK-ja. Običajna posodobitev ohrani podatke. Obnovitev iz kopije zamenja trenutno stanje.

## Preizkus izdaje

Uspelo je 14 ciljanih testov JVM in 8 testov Android. Lint je sporočil 0 napak in 17 opozoril. Na emulatorju je aplikacija ob simuliranem signalu GPS prešla iz čakanja v merjenje brez dodatnega dotika.

Po namestitvi podpisanega APK-ja čez 1.1.12 na emulatorju je ostalo vseh 21 testnih voženj, 5 priljubljenih lokacij in 3 priloge. Lokalni testni prejemnik je prebral dve datoteki. Za 9 službenih voženj decembra 2026 je Excel vseboval en list »Vožnje« in skupaj 703,8 km. Povračilo 316,25 € se je ujemalo v PDF-ju, Excelu in aplikaciji. Preizkus ni vključeval fizičnega telefona ali pošiljanja pošte.
