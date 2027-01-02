# Boodschappen tester — eerste fase

Deze afzonderlijke workflow controleert de bestaande app op editie-2. Hij wijzigt geen appcode, publiceert geen release en gebruikt geen AI, API-sleutel of ChatGPT-abonnementstegoed. GitHub Actions heeft eigen gebruiksvoorwaarden en limieten.

## Gebruik

Een relevante push naar editie-2 of tester/boodschappen-basis start de controle. Een pull request naar editie-2 start eveneens de controle. Dubbele uitvoeringen binnen dezelfde groep worden gestopt; de taak duurt maximaal 35 minuten. Individuele test- en bouwstappen hebben ook een limiet. Er zijn geen automatische herhaallussen.

Open de workflowrun in GitHub Actions en lees de samenvatting. Onder Artifacts staat het rapport met individuele controles en eventuele bestaande previews; bewaring is zeven dagen. Bij abrupt stoppen, uitval van GitHub of falend ophalen van broncode kan rapportage ontbreken. Dat is nooit een geslaagde controle.

workflow_dispatch is voorbereid. GitHub toont de handmatige startmogelijkheid pas wanneer deze workflow ook op de standaardtak aanwezig is. Zolang hij alleen op de testtak staat, start hij via een push. Wijzig de standaardtak of bestaande releaseworkflows hiervoor niet ongemerkt.

## Wat wordt gecontroleerd?

1. De rapportcontrole test zichzelf met geldige en bewust kapotte voorbeeldrapporten.
2. De bestaande JUnit/Robolectric-tests draaien opnieuw, zonder oude testresultaten te hergebruiken.
3. Een debug-APK wordt gebouwd zonder de releasesleutel te herstellen.
4. Alle 147 bestaande testmethoden staan bij naam in scripts/required_tests.json. Een ontbrekende, mislukte of overgeslagen methode blokkeert een geslaagde uitslag. Extra tests met fouten blokkeren ook. Robolectric kan methoden in meerdere Android-configuraties uitvoeren; het aantal uitvoeringen kan daarom hoger zijn dan 147.
5. Een JSON-rapport, leesbaar rapport en oorspronkelijke JUnit-rapporten worden ook na testfouten bewaard, voor zover de runner beschikbaar blijft. Het rapport bevat de broncodecommit; bij een geslaagde debug-build wordt ook de APK-checksum bewaard. De debug-APK wordt niet als release aangeboden en gebruikt een andere ondertekening dan de bestaande app.

Verwijder verplichte controles niet om een rode uitslag groen te maken. Een inhoudelijke wijziging van de controlelijst hoort met uitleg bij de codebeoordeling.

## Betekenis van de uitslag

- geslaagd: lokale tests/Robolectric en debug-build voldeden aan de controles.
- mislukt: controles leverden fouten, overgeslagen/ontbrekende tests of een mislukte uitvoering op.
- geblokkeerd: bruikbaar testbewijs of een geldige controlelijst ontbreekt.
- niet getest: individuele controle is niet uitgevoerd; dit geeft geen goedkeuring.

Een geslaagde testronde is geen volledige appgoedkeuring. De workflow bevat nog geen echte ML Kit-fotoherkenning, emulatorbediening, installatie-update, werkelijk beëindigen van het appproces of praktijktest van camera en prestaties. Deze staan expliciet als niet getest in elk rapport.

## Volgende fase

Voeg geanonimiseerde bonfoto's met vooraf gecontroleerde verwachtingen toe en test op een Android-emulator de route foto → OCR → controle → opslaan → Producten → Vergelijken. Test vervolgens heropenen en een installatie-update met bewaarde gegevens. Camera en prestaties vereisen daarnaast een echte telefoon.

De repository is openbaar. Gebruik uitsluitend fictieve of geanonimiseerde testgegevens; publiceer geen klantgegevens, privébonnen of sleutels in rapporten of screenshots.
