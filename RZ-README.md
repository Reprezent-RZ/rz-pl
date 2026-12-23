# RZ Player 1.0 – SK/CZ

Independent personal fork of [mpvNova](https://github.com/Laskco/mpvNova), source revision `41d1832`. The original application wrapper and its dependencies retain their original licenses; see LICENSE, COPYING.GPLv3 and app/src/main/assets/licenses. Original mpvNova authors are credited; RZ Player is not an official release.

## Zmeny
- Vlastný názov a ikona; package `sk.rz.player` (debug: `sk.rz.player.debug`).
- Slovenské a české texty Android resources, strojový preklad s ručnou kontrolou hlavných nastavení. Niektoré špecializované výrazy, texty z knižníc a dynamické texty môžu zostať v angličtine. Jazyk sa riadi systémom alebo sa dá vybrať v Settings > General > App language.
- Pri prvom štarte na Android TV (Leanback/TV UI mode) vznikne `mpv.conf` s `hwdec=mediacodec` a `vo=mediacodec_embed`, iba ak používateľ nemá vlastný súbor. Nastavenie automatického fallbacku dekodéra je vypnuté a vyberie sa režim `mpv_conf`. Mobil si ponechá pôvodné nastavenia. Nastavenia možno zmeniť v Pokročilé.
- HLS MIME deklarácie pre externé prehrávanie v Nuvio (zmeny zodpovedajúce HLS FIX2, vrátane application/x-mpegURL). Natívne prehrávacie knižnice z upstream sú nedotknuté.
- Oddelený aktualizačný kanál; sťahovanie oficiálnych mpvNova aktualizácií je vypnuté. Budúce verzie RZ treba nainštalovať ako samostatný update APK s rovnakým podpisom.

## Zostavenie
JDK 21, Android SDK platforma 37.2, build tools 37.0.0, NDK 30.0.16248370. Príkaz `bash gradlew :app:assembleDefaultDebug` vytvorí testovacie APK pre jednotlivé ABI aj universal. V originálnom Gradle projekte je podporované aj vlastné release podpisovanie – pozri `keystore.properties.example`. Použiť vlastný kľúč, nie oficiálny mpvNova kľúč.

## 1.1 – mobilný dotyk
Jedno ťuknutie na obraz: zobraziť/skryť ovládanie. Dvojité ťuknutie vľavo/vpravo: posun podľa nastaveného kroku. Dvojité v strede: pauza/pokračovanie. Platí mimo režimu TV.

## 1.4 – mobil a STORE MP4
- Mobilné dialógy využívajú dostupnú šírku okna (s okrajom); TV si zachováva pôvodné rozmery.
- Editor mpv.conf/input.conf má na mobile samostatný riadok Clear, Cancel/Save, posúvateľný obsah a písmo monospace.
- Mobilné nadpisy nastavení sa zalamujú, vodorovná lišta ovládacích prvkov počas prehrávania je dotykovo posúvateľná. Dotyk mimo ovládacích prvkov má aj záložný handler v aktivite. Gestá 1.1 ostávajú zachované.
- Archive descriptor v1 akceptuje voliteľné `media: mp4`, prehráva cez lokálny HTTP s video/mp4 a video.mp4; staré deskriptory bez media naďalej znamenajú MKV. Server WS 1.4 je samostatný patch. Natívny libmpv, dekódovanie ani TV conf nemeníme.
- Testovací build; reálne zariadenia a Nuvio treba otestovať. Podpis APK sa nesmie zamieňať s oficiálnym mpvNova.

## 1.5 – upratanie rozhrania
- Zachovaný vzhľad, dotykové gestá, TV navigácia, konfigurácia mpv a prehrávanie archívov z 1.4.
- Zvuk a titulky majú vlastné sekcie; existujúce kľúče nastavení zostávajú rovnaké.
- Vývojárske nastavenia, informácie o zariadení a export diagnostiky sú v Pokročilé.
- Zálohovanie a obnova zostávajú dostupné, vrátane licencií a súkromia.
- Aktualizácie, história vydaní a propagačná podpora mpvNova nie sú v hlavnom menu; automatické plánovanie kontrol a karta aktualizácie v prehrávači sú vypnuté. Neaktívne upstream implementácie sa zatiaľ ponechávajú kvôli malému rozsahu zmien.
- Upravené slovenské a české popisy hlavných sekcií, verzia 1.5-rz (9063), rovnaký debug package.

## 2.0 – príprava distribúcie
- Zachované jadro 1.5, konfigurácia, archívny proxy, dotyk, TV ovládanie a jazykové súbory.
- versionName 2.0-rz, versionCode 9200, package sk.rz.player.debug (kvôli aktualizácii 1.5).
- Variant s historickou príponou .debug je teraz nastavený ako nedebugovateľný; rovnaký existujúci podpis. Kľúč NIE JE súčasťou zdroja.
- RZ Installer (sk.rz.installer) číta najnovšie verejné vydanie Reprezent-RZ/rz-pl, vyberie správne ABI, overí SHA-256 ak je dostupné v GitHube, presný package a certifikát. Používateľ potvrdí inštaláciu v systéme. SK/CZ, bez natívnych knižníc.
- Nový workflow je riadený ručne a iba zostaví testovacie APK; nič automaticky nezverejní.
- Toto je pripravený zdroj, nie potvrdený zostavený Player 2.0. Gradle závislosti v aktuálnom prostredí neboli dostupné. Installer bol zostavený a overený, ale ešte neotestovaný na TV.


## 3.0 – minimalistické rozhranie a aktualizácie

[Stiahnuť RZ Player 3.0](https://github.com/Reprezent-RZ/rz-pl/releases/tag/v3.0).

- Základ: testovaný RZ Player 2.7 Minimal Test 2; zachované prehrávacie jadro.
- Jednotné rozhranie telefónu a TV a tri úrovne nastavení.
- Preferovaný a náhradný jazyk zvuku a titulkov.
- RZ aktualizácie z verejných GitHub Releases sa kontrolujú na pozadí pri otvorení aplikácie alebo externého prehrávania, najviac raz za 60 minút. Ručná kontrola zostáva k dispozícii.
- Aktualizáciu možno potvrdiť, odložiť o 24 hodín alebo preskočiť konkrétnu verziu. Pred inštaláciou sa overuje balík, verzia, veľkosť, SHA-256 a podpis; samotnú inštaláciu potvrdzuje Android.
- versionName 3.0-rz, versionCode 10000, package sk.rz.player.debug; existujúci podpis.
