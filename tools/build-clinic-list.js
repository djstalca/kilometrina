// Pripravi app/src/main/assets/clinics.tsv iz delovnega zvezka Zobozdravstvo-NIJZ-AJPES.xlsx.
// Uporaba: razširi .xlsx (je zip) v prazno mapo, nato: node tools/build-clinic-list.js <mapa> <izhod.tsv>
// Stolpci: ime, ulica in številka, poštna številka, pošta, občina (samo kadar se razlikuje od pošte), širina, dolžina.
// Koordinate so iz tools/clinic-coordinates.json (GURS, Register naslovov); naslov brez zadetka ostane brez njih.
// V seznam gredo samo imena in naslovi ordinacij, brez davčnih in matičnih številk.
const fs = require('fs');
const path = require('path');

const [dir, out] = process.argv.slice(2);
const plain = s => s.replace(/<[^>]+>/g, '').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"')
  .replace(/&apos;/g, "'").replace(/&amp;/g, '&');
const read = file => fs.readFileSync(path.join(dir, 'xl', file), 'utf8');
const shared = [...read('sharedStrings.xml').matchAll(/<si>(.*?)<\/si>|<si\/>/gs)].map(m => plain(m[1] || ''));
// Prve štiri vrstice so naslov, opombi in glava.
const sheet = n => [...read(`worksheets/sheet${n}.xml`).matchAll(/<row [^>]*?(?:\/>|>(.*?)<\/row>)/gs)].slice(4).map(row => {
  const cells = {};
  for (const c of (row[1] || '').matchAll(/<c r="([A-Z]+)\d+"([^>]*?)(?:\/>|>(.*?)<\/c>)/gs)) {
    const raw = plain((c[3] || '').match(/<v>(.*?)<\/v>/s)?.[1] || '');
    cells[c[1]] = (/t="s"/.test(c[2]) ? shared[+raw] : raw).replace(/\s+/g, ' ').trim();
  }
  return cells;
});

const set = text => new Set(text.split(' '));
const cap = w => w.charAt(0).toUpperCase() + w.slice(1).toLowerCase();

// Register je v velikih črkah; te besede so v imenih občne in dobijo malo začetnico.
const COMMON = set('dom zobna zasebna zasebni zasebno ordinacija ambulanta zobozdravstvo zobozdravstvena zobozdravstvene zobozdravstveno '
  + 'zobozdravstveni zobozdravstva zavod in lokacija center dejavnost dejavnosti za storitve zobozdravnica zobozdravnik specialistična '
  + 'specialist stomatologije zdravstvena zdravstvene zdravstveni zdravstvo zdravje dentalni dentalne na ob pri pod varstvo studio oralna '
  + 'kirurgija uprava izvrševanje kazenskih sankcij odraslih odrasle otroke mladino mladinskega klinika stomatološka poslovna enota splošna '
  + 'splošno zdrave dlesni estetika estetsko endodontska endodontija parodontologija šolska ortodontska ortodont ortodontija '
  + 'zunajbolnišnična diagnostični implantologija implantologijo čeljustna drugi šola osnovna medicinski medicinska medicine fakulteta '
  + 'ulica cesta trg naselje pot vas mesto dr dent med stom spec prot mag prim zob zdr post v s z k doktor');
const ACRONYMS = set('ZD PE OŠ OZG UKC SBK RS ZZ ŽZD SZO DDM VZ II III IV');
const nameWord = (w, first) => {
  const low = w.toLowerCase();
  if (/^(d\.o\.o|d\.n\.o|s\.p|dent\.med|dr\.dent|dr\.stom)$/.test(low)) return low;
  if (ACRONYMS.has(w) || /\d/.test(w) || (w.length > 1 && !/[AEIOUY]/.test(w) && !COMMON.has(low))) return w;
  return COMMON.has(low) && !(first && !/^(dr|mag|prim)$/.test(low)) ? low : cap(w);
};
const readable = text => {
  let first = true;
  return text.replace(/\bS\.? ?P ?\.?(?=\s*$|,)/, 'S.P.').replace(/\bDR\. ?DENT\. ?MED\b\.?/g, 'DR. DENT. MED.')
    .replace(/\.(?=[A-ZČŠŽ]{3})/g, '. ')
    .replace(/[^\s,()"\-+/]+/g, token => {
      const dots = token.match(/\.*$/)[0];
      const result = nameWord(token.slice(0, token.length - dots.length), first) + dots;
      first = false;
      return result;
    }).trim();
};

const SMALL = set('pri na ob pod v in nad po za mesto vas');
const SECOND_LANGUAGE = / - (CAPODISTRIA|SICCIOLE|PORTOROSE|ISOLA|PIRANO|ANCARANO|LENDVA|DOBRONAK|PARTOSFAL)$/;
// Vir predolge nazive pošt odreže.
const CUT = { 'PODGORJE PRI SLOVENJ GRAD': 'Podgorje pri Slovenj Gradcu' };
const town = text => CUT[text] || text.replace(SECOND_LANGUAGE, '').split(/( - | |-)/)
  .map((w, i) => i > 0 && SMALL.has(w.toLowerCase()) ? w.toLowerCase() : cap(w)).join('');

const STREET = set('ulica cesta trg pot naselje ul. c. brigade brigad odreda svobode zmage nabrežje podhod cona žrtev puntarjev komandanta '
  + 'maršala kneza heroja bratov talcev drevored park revolucije grupe odredov borcev bataljona divizije armije tabora bratstva enotnosti '
  + 'novine komune fronte pravde pomorščakov severno mejo gozdom hribom vratih domu igrišču vasi log dr. maja junija julija avgusta '
  + 'septembra oktobra novembra decembra januarja februarja marca aprila').add('pl.');
const street = text => text.replace('DVO AKOVA', 'DVOŘAKOVA').replace(/([A-ZČŠŽ]{3})(\d)/, '$1 $2').replace(/\.(?=[^\s.])/g, '. ').replace(/(\d) ([A-ZČŠŽ])$/, '$1$2').split(/\s+/)
  .map((w, i) => /^\d/.test(w) ? w.toLowerCase()
    : /^(I|II|III|IV|VI|VII|XXX|OF|NOB|OŠ)\.?$/i.test(w) ? w.toUpperCase()
      : i > 0 && (STREET.has(w.toLowerCase()) || SMALL.has(w.toLowerCase())) ? w.toLowerCase() : cap(w)).join(' ');

// D96/TM (EPSG:3794) v zemljepisno širino in dolžino, elipsoid GRS80.
const toLatLon = ([east, north]) => {
  const a = 6378137, f = 1 / 298.257222101, k = 0.9999, e2 = f * (2 - f), e4 = e2 * e2, e6 = e4 * e2, ep = e2 / (1 - e2);
  const mu = (north + 5000000) / k / (a * (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256));
  const e1 = (1 - Math.sqrt(1 - e2)) / (1 + Math.sqrt(1 - e2));
  const p = mu + (3 * e1 / 2 - 27 * e1 ** 3 / 32) * Math.sin(2 * mu) + (21 * e1 ** 2 / 16 - 55 * e1 ** 4 / 32) * Math.sin(4 * mu)
    + 151 * e1 ** 3 / 96 * Math.sin(6 * mu) + 1097 * e1 ** 4 / 512 * Math.sin(8 * mu);
  const s = Math.sin(p), t = Math.tan(p) ** 2, c = ep * Math.cos(p) ** 2;
  const n = a / Math.sqrt(1 - e2 * s * s), r = a * (1 - e2) / (1 - e2 * s * s) ** 1.5, d = (east - 500000) / (n * k);
  const lat = p - n * Math.tan(p) / r * (d ** 2 / 2 - (5 + 3 * t + 10 * c - 4 * c * c - 9 * ep) * d ** 4 / 24);
  const lon = (d - (1 + 2 * t + c) * d ** 3 / 6 + (5 - 2 * c + 28 * t - 3 * c * c + 8 * ep + 24 * t * t) * d ** 5 / 120) / Math.cos(p);
  return [lat * 180 / Math.PI, 15 + lon * 180 / Math.PI].map(v => v.toFixed(5));
};
const coordinates = JSON.parse(fs.readFileSync(path.join(__dirname, 'clinic-coordinates.json'), 'utf8')).naslovi;

const MAX_NAME = 60;
const cut = (text, length) => text.length <= length ? text : text.slice(0, length + 1).replace(/[\s,-]+\S*$/, '')
  .replace(/([\s,-]+(in|za|na|dr\.?|dr\. dent\.?))+$/, '');

const shortName = Object.fromEntries(sheet(3).map(r => [r.D, r.C]));
const clinics = sheet(2).filter(r => !/BREZ AMBULANTE/.test(r.E)).map(r => ({
  name: shortName[r.G] || readable(r.A), street: street(r.C), post: r.D.slice(0, 4), town: town(r.D.slice(5)), municipality: town(r.B),
}));

// Lokacija se v aplikaciji prepozna po imenu, zato ima isti izvajalec na vsakem naslovu svoje ime.
const addresses = new Map();
for (const c of clinics) {
  const key = c.name.toLowerCase();
  if (!addresses.has(key)) addresses.set(key, new Map());
  addresses.get(key).set(`${c.street}|${c.post}`, c.town);
}
for (const c of clinics) {
  const towns = [...addresses.get(c.name.toLowerCase()).values()];
  const suffix = towns.length < 2 ? '' : towns.filter(t => t === c.town).length > 1 ? c.street
    : c.name.toLowerCase().includes(c.town.toLowerCase()) ? '' : c.town;
  c.label = suffix ? `${cut(c.name, MAX_NAME - suffix.length - 2)}, ${suffix}` : cut(c.name, MAX_NAME);
}
const lines = [...new Map(clinics.map(c => {
  const point = coordinates[`${c.street}|${c.post}`];
  const municipality = c.town.startsWith(c.municipality) ? '' : c.municipality;
  return [`${c.label}|${c.street}|${c.post}`.toLowerCase(),
    [c.label, c.street, c.post, c.town, municipality, ...(point ? toLatLon(point) : ['', ''])].join('\t')];
})).values()].sort((a, b) => a.localeCompare(b, 'sl'));
fs.writeFileSync(out, lines.join('\n') + '\n');

const byName = new Map();
let located = 0;
lines.forEach(line => {
  const [name, address, post, , , lat] = line.split('\t');
  if (lat) located += 1;
  byName.set(name.toLowerCase(), (byName.get(name.toLowerCase()) || new Set()).add(address + post));
});
const repeated = [...byName].filter(([, places]) => places.size > 1).map(([name]) => name);
console.log(`${lines.length} lokacij, ${located} s koordinatami, ${fs.statSync(out).size} B, najdaljše ime ${Math.max(...lines.map(l => l.indexOf('\t')))}`);
console.log(`Isto ime na več naslovih: ${repeated.join(' | ') || 'ni'}`);
