# CommandeVolant — prototype 0.2

Télécommande Android 9+ avec deux grands boutons, via Bluetooth Classic HID Consumer Control. Le téléphone émet les commandes Volume Increment (0xE9) et Volume Decrement (0xEA), puis relâche le bouton. Aucun accès root, ADB, serveur, Internet, modification de firmware ni application côté autoradio n'est requis pour ce premier essai. Aucun niveau de volume réel n'est remonté : « envoyé » ne garantit pas que le poste l'a appliqué.

## Nouveautés 0.2

- Icône Android adaptative : télécommande rétro, sans texte, inspirée du logo.
- Appui maintenu sur + ou − : répétition de commandes HID individuelles, avec relâchement entre chaque commande.
- Après 20 secondes sans interaction, quand l'autoradio est connecté et la fenêtre active : écran noir, luminosité minimale, barres système masquées. Le téléphone reste éveillé et non verrouillé. Le premier toucher rétablit l'affichage sans commande audio ; la veille est désactivable par la case prévue à cet effet. Sur LCD, le rétroéclairage peut rester visible ; ce n'est pas une extinction physique de la dalle. Le bouton physique de mise en veille conserve son fonctionnement normal.
- Un APK debug généré sur une nouvelle machine peut avoir une signature différente : en cas de refus de mise à jour par Android, désinstaller la v0.1 puis installer la v0.2 (l'association Bluetooth système est normalement conservée).

## Compilation

- Dans GitHub, ouvrir Actions > Construire APK Android, sélectionner une exécution réussie et télécharger l'artefact CommandeVolant-debug. Extraire app-debug.apk. Il s'agit d'un APK de test signé avec une clé debug, pas d'une publication Play Store. Le workflow se lance sur push ou manuellement (Run workflow).
- Ou ouvrir le dossier dans Android Studio, choisir JDK 17 / Gradle 8.7, installer Android SDK 34 et compiler via Build > Build APK(s). En ligne de commande avec Gradle 8.7 installé : gradle :app:assembleDebug. Aucun wrapper Gradle fourni.

## Essais à l'arrêt

1. Installer l'APK sur le téléphone Android (pas sur le poste). Autoriser Appareils à proximité et activer Bluetooth.
2. Pour isoler le test, arrêter temporairement Android Auto. Associer le téléphone et l'autoradio dans les réglages Bluetooth. Le bouton Bluetooth de l'application rend le téléphone détectable pour 120 secondes si besoin ; rechercher depuis l'autoradio. Ne pas supprimer l'association existante sans nécessité.
3. Revenir dans CommandeVolant et Actualiser. Sélectionner le nom / l'adresse du poste, puis Connecter. Accepter une éventuelle demande d'association. Le statut doit indiquer Connecté.
4. À faible volume, jouer un média sur le poste et appuyer une fois sur + puis −. Vérifier la réaction du volume réel, pas seulement le statut de la télécommande. Tester ensuite avec Android Auto USB puis sans fil si disponible. L'application doit rester ouverte au premier plan ; aucune automatisation arrière-plan en v0.2.
5. Si le profil HID est inaccessible, si le poste refuse la connexion, ou si les commandes ne changent pas le volume, relever le modèle du poste et du téléphone ainsi que le statut de l'application. Certains postes chinois ont un Bluetooth géré par une puce externe et un volume géré par le MCU : HID peut ne pas être pris en charge ou être sans effet sur l'amplificateur. Le second prototype possible serait une application réceptrice installée sur le poste (Bluetooth RFCOMM ou réseau local) avec AudioManager, à valider également sur le matériel.

Ne pas manipuler le téléphone en conduisant. Un appui bref envoie une commande, un appui maintenu répète après 400 ms puis toutes les 180 ms. Relâcher, sortir du bouton, perdre la connexion ou quitter l'application arrête la répétition. Pas de prise en charge USB HID dans cette version : le câble Android Auto ne fournit pas automatiquement un canal de commande à une application Android ordinaire.

Références : https://developer.android.com/reference/android/bluetooth/BluetoothHidDevice ; https://source.android.com/docs/core/interaction/input/keyboard-devices ; https://developer.android.com/reference/android/media/AudioManager
