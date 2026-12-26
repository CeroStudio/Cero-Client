# Roadmap — CeroClient en jeu

Objectif : offrir en jeu une expérience proche de Lunar Client (HUD, modules, menu, performances) sur 19 versions de Minecraft.

## Périmètre

| | Menu Play | Instances |
|---|---|---|
| Versions | Les 19 versions ci-dessous | Toutes, sans limite |
| Loader | Loader maison | Vanilla, Fabric, Forge, NeoForge ou Quilt |
| CeroClient | Intégré | À venir sous forme de mod Fabric (étape 5) |

## Versions prises en charge

Les versions sont regroupées par famille : un même adaptateur doit pouvoir servir toute une famille.

| Famille | Versions | Java | Fenêtre | Noms du code | Dessin de l'interface |
|---|---|---|---|---|---|
| **A — Legacy** | 1.7.10, 1.8.9, 1.12.2 | 8 | LWJGL 2 | SRG / MCP | OpenGL direct |
| **B** | 1.14.4, 1.15.2 | 8 | GLFW | Mappings Mojang | Sans `PoseStack` |
| **C** | 1.16.5, 1.17.1, 1.18.2, 1.19.4 | 8 / 16 / 17 | GLFW | Mappings Mojang | `PoseStack` |
| **D** | 1.20.1, 1.20.4, 1.21.1, 1.21.4 | 17 / 21 | GLFW | Mappings Mojang | `GuiGraphics` |
| **E** | 1.21.11 | 21 | GLFW | Mappings Mojang | `GuiGraphics`, rendu différé |
| **F** | 26.1, 26.2, 26.3, 26.4, 26.4.1 | 25 | GLFW, puis SDL dès 26.3 | Non obfusqué | `GuiGraphicsExtractor`, rendu différé |

Java, fenêtre et mappings ont été vérifiés dans les métadonnées Mojang le 26/12/2026. La colonne « Dessin » a été confirmée dans le code de chaque version.

**Versions pilotes :** 1.8.9 (A) et 1.21.11 (E). Chaque fonctionnalité y est validée avant d'être portée ailleurs.

## Étape 0 — Cadrage

- [x] Limiter le menu Play aux 19 versions (`playVersions` dans `assets/js/core/config.js`)
- [x] Aligner `testVersions` dans `agent/build.gradle.kts`
- [x] Laisser toutes les versions disponibles dans les instances
- [x] Choisir le loader : maison pour Play, Fabric pour CeroClient dans les instances
- [x] Proposer 26.4 et son correctif 26.4.1

**Terminé quand :** le menu Play propose exactement les versions voulues.

## Étape 1 — Fondations de l'agent

- [x] Lancer les 19 versions avec l'agent et noter le résultat de chacune (voir ci-dessous)
- [x] Corriger le remapping sous Java 8 : `FileAlreadyExistsException` dans `JarRemapper.stripSignatureAndManifest`
- [x] Ne jamais garder un `*.mapped.jar` incomplet : écrire dans un fichier temporaire, puis renommer
- [x] `CeroMixinService` : garder une référence au classloader du jeu au lieu de dépendre de celui du thread courant
- [x] `EventBus` : isoler les erreurs des listeners, trier à l'inscription plutôt qu'à chaque envoi, permettre la désinscription
- [x] Événements monde/serveur sur les 19 versions : `WorldTracker` suit l'état du jeu à chaque tick
- [x] Sélection des mixins par famille (`GameFamily`, `MixinConfigs`), avec échec visible si une injection ne trouve pas sa cible
- [x] Limiter les logs `[DEBUG]` de `CeroMixinService` (`-Dcero.debug=true` pour les retrouver)
- [x] Tests unitaires : `EventBus`, `CapabilitySet`, conversion des mappings
- [x] Test automatique : `python3 tests/launch/run.py` (Linux, KWin)

**Terminé quand :** les 19 versions démarrent et envoient tick, connexion et déconnexion.

### Résultats du 26/12/2026 (Linux, joueur hors ligne)

Les 19 versions passent le scénario de `tests/launch/run.py` : menu principal, création d'un monde et sortie, connexion à un serveur et départ, reconnexion puis éjection à la fermeture du serveur. Les événements reçus sont exactement ceux attendus.

Non testé : Windows, macOS, compte Microsoft, vrai serveur distant, changement de serveur derrière un proxy (couvert seulement par un test unitaire).

## Étape 2 — Accès au jeu

- [x] Événements : `RenderHudEvent`, `KeyEvent`, `MouseButtonEvent`, `MouseScrollEvent`, `ScreenOpenEvent`, `ScreenCloseEvent`, `ChatEvent`
- [x] API de dessin (`Draw`) : texte, rectangle, texture, échelle, taille d'écran
- [x] API joueur et monde (`CeroApi.game()`) : position, FPS, ping, vie, armure, objet en main, effets, touches
- [x] Des adaptateurs par façon de dessiner, dans `core/game` : `LegacyDraw` (A), `ClassicDraw` (B, C), `GraphicsDraw` (D, E, F)
- [x] Modules et adaptateurs indépendants du loader : tous les noms de Minecraft passent par `Reflect`, seul endroit à traduire pour Fabric
- [x] Implémentation sur les pilotes, puis portage aux autres familles

**Terminé quand :** le même code affiche les FPS en 1.8.9 et en 1.21.11.

### Résultats du 26/12/2026 (Linux)

Le même code (`tests/launch/GameCheck.java`) affiche le même HUD sur les 19 versions, vérifié sur une capture de chacune.

- À partir de 1.14.4, clavier et souris sont testés en appelant la méthode du jeu, pas avec un vrai périphérique.
- L'armure n'est pas testée en 1.7.10, où aucune commande ne permet de l'équiper.
- Le coût du dessin en FPS n'est pas mesuré.
- Les événements clavier et souris ne sont pas annulables : à prévoir pour le menu de l'étape 4.

## Étape 3 — Modules

- [x] Classe `Module` : activation à chaud, catégorie, raccourci clavier
- [x] Réglages typés : booléen, nombre, couleur, choix, touche
- [x] Sauvegarde par `ConfigApi`, avec profils (`cero/config/profile-<nom>.properties`)
- [x] Premiers modules HUD : FPS, CPS, touches, coordonnées, ping, armure, effets
- [x] Premiers modules de jeu : zoom, toggle sprint, luminosité
- [x] Respecter les règles des serveurs : un module interdit s'éteint sur le serveur et revient ensuite

**Terminé quand :** dix modules fonctionnent sur les deux pilotes et gardent leurs réglages après redémarrage.

### Résultats du 26/12/2026 (Linux)

Les dix modules fonctionnent sur les 19 versions, captures à l'appui. Le redémarrage est testé sur les deux pilotes.

- Au premier lancement, seuls FPS et zoom (touche C) sont actifs.
- Aucune règle de serveur n'est fournie : aucun des dix modules n'est a priori concerné. Elles s'ajoutent dans `cero/config/server-rules.properties` (`module=domaine1,domaine2`).
- Un appui de moins de 50 ms sur la touche de sprint peut passer inaperçu du sprint continu.
- Le zoom ne réduit pas la sensibilité de la souris.

## Étape 4 — Interface en jeu

- [x] Menu des modules (Shift droit) : recherche, catégories, réglages, profils
- [x] Éditeur de HUD : déplacer, redimensionner, aligner
- [x] Traductions (français, anglais, allemand, espagnol), comme dans le launcher
- [x] Menu principal aux couleurs de CeroClient
- [x] Nouveau style : police, icônes Phosphor (MIT), coins arrondis, cartes, profils toujours visibles
- [x] Disposition et thèmes en XML : adaptés à la taille de la fenêtre, modifiables par le joueur
- [x] Éditeur de HUD complet : ajouter, retirer et configurer sur place

**Terminé quand :** un joueur configure tout sans modifier de fichier.

### Résultats du 26/12/2026 (Linux)

Un joueur simulé ouvre le menu, cherche un module, change des réglages, crée et supprime un profil, puis déplace un module : tout passe sur les 19 versions.

- Le texte de Minecraft passait par-dessus le menu principal, de la 1.15.2 à la 1.21.4. La correction est vérifiée sur 1.15.2, 1.18.2 et 1.21.4 seulement.
- La saisie de texte est corrigée en 26.1 et 26.2. Le chinois et le japonais n'ont pas été essayés.
- Le texte est vérifié en français seulement : les trois autres langues sont complètes, mais leur affichage n'a pas été regardé.

### Nouveau style

L'interface est dessinée par le client à la taille exacte de la fenêtre, puis affichée par le jeu : le rendu est le même partout.

- **Thèmes :** le bouton « Créer mon thème » copie le thème actuel dans `cero/themes/`. `theme.xml` contient les couleurs et les arrondis, `menu.xml` la disposition, `icons/` des icônes SVG facultatives. Une erreur dans un fichier est affichée, et le thème d'origine prend le relais.
- **Tests :** `run.py --quick <version>` vérifie les écrans en une minute environ. `UiTest` dessine l'interface sans lancer le jeu, dans `agent/build/ui`.
- **Versions vérifiées :** 1.7.10, 1.8.9, 1.14.4, 1.15.2, 1.16.5, 1.18.2, 1.21.4, 1.21.11 et 26.4.1. Le nouveau style n'a pas été essayé sur les autres.
- **Coût mesuré, menu ouvert (fenêtre 854 × 480) :** environ 0,4 ms par image au repos et 3 ms quand un contrôle change. Tout repeindre prend environ 27 ms en 1080p et 79 ms en 4K : cela arrive à l'ouverture, et en partie pendant le défilement.

## Étape 5 — Instances et performances

- [ ] Instances Fabric (familles B à F) : fournir CeroClient sous forme de mod Fabric
- [ ] Instances Fabric : tester la cohabitation avec Sodium et Iris
- [ ] Menu Play : optimisations propres au loader maison, qui ne charge pas les mods Fabric
- [ ] Décider du sort des instances Forge, NeoForge et Quilt
- [ ] Mesurer FPS, mémoire et temps de démarrage face au jeu d'origine

**Terminé quand :** CeroClient et Sodium tournent ensemble dans une instance 1.21.11.

## Étape 6 — Social et cosmétiques

- [ ] Amis et messages en jeu, via le launcher et le serveur existants
- [ ] Invitation dans un monde
- [ ] Capes, puis autres cosmétiques
- [ ] API pour les serveurs : modules interdits, waypoints

## Ordre de portage

1. **Pilotes :** 1.8.9 et 1.21.11
2. **Familles proches :** 1.7.10 et 1.12.2, puis D
3. **Version actuelle :** famille F
4. **Le reste :** C, puis B

## Compatibilité entre loaders

Les adaptateurs doivent fonctionner avec les deux loaders. Point d'attention : le loader maison utilise les noms Mojang, alors que Fabric utilise ses noms « intermediary » jusqu'à la famille E ; il faudra donc remapper le mod. Fabric existe pour les 16 versions des familles B à F, mais pas officiellement pour la famille A.
