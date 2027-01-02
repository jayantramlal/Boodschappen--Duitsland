# Boodschappen Duitsland – editie 2 (2.0.0 kandidaat)

Herstelpunt: `herstelpunt-v1.0.8`, commit `5c31ef3d0caacec8bc48422de49f4bb140791d81`. Dit bevat de complete laatste 1.0.8-broncode inclusief scanner- en reviewcorrecties. Er waren geen GitHub Releases aanwezig; dit herstelpunt is een broncodeherstelpunt en geen afzonderlijk gearchiveerde oude APK.

De hoofdinterface is opnieuw geschreven rond Producten, Winkels, Vergelijken en Bonnen, met thema 4 als vaste vormgeving. De scanner, controle vóór opslaan, database en ontvangstbestanden blijven compatibel met 1.0.8. De app behoudt dezelfde package en bestaande releasesleutel. Voor een nieuw ontwerp is geen destructieve databasereset nodig.

- Producten en zoeken lezen de daadwerkelijk opgeslagen bonregels, zonder verplichte barcode of online catalogus. Historische regels zijn direct zichtbaar.
- Winkels verschijnen uitsluitend vanuit opgeslagen aankopen. Bekende winkellogo’s zijn lokaal beschikbaar; overige logo’s kunnen worden gekozen.
- Productfoto’s kunnen vanuit een afbeelding worden toegevoegd en worden privé opgeslagen. Een kassabon bevat geen productfoto: onbekende afbeeldingen worden eerlijk als ontbrekend getoond.
- Vergelijken gebruikt per winkel de laatste bekende bonprijs. Alleen exact dezelfde naam (hoofdletter/ruimte ongevoelig) wordt samen gegroepeerd. De gebruiker moet inhoud, gewicht en variant controleren. Dit is geen actuele aanbiedingsprijs of gegarandeerde EAN-match. Een prijs opent de oorspronkelijke aankoop.
- Bonnen kunnen direct als afbeeldingen worden getoond of eerst als kaart worden geopend. Zoeken op winkel/datum, datumkiezer, winkelfilter, meerdere pagina’s en openen in een externe afbeeldingenapp zijn beschikbaar.
- Nieuwe producten zonder barcode krijgen een stabiele naamgebaseerde interne ID. Oude regels en catalogus-ID’s blijven behouden.
- Bouw en regressietests lopen in GitHub Actions op `editie-2`. Dit is een testkandidaat tot installatie en praktijkcontrole zijn afgerond.

## Logo-attributie

Monochrome winkelmerken: Simple Icons (CC0), https://github.com/simple-icons/simple-icons. Bronbestanden: `icons/lidl.svg`, `rewe.svg`, `kaufland.svg`, `edeka.svg`, `albertheijn.svg` op tak `develop`, omgezet naar Android VectorDrawable. Merkrechten blijven bij hun eigenaren.

## Praktijkcontrole op Android

Installeer als update over 1.0.8; controleer oude bonnen, productzoekfunctie, foto’s kiezen, scanner opstarten, geen OCR-producten, correcties, twee bonnen met dezelfde productnaam, meerdere winkels, datums, galerievoorkeur en terugkeren vanuit de scanner. Controleer kleine schermen, schermrotatie en lettergrootte. De geautomatiseerde tests vervangen deze cameracontrole niet.
