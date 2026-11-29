# Journal IA — Kilasy

Outil utilisé : Claude (claude.ai), en conversation
Exercice : C2, SMS simulé à la publication d'une note
Date : 29/11/2026, entre 19:58 et 20:15 environ

Je ne réorganise pas le code existant. Dans ce journal je note ce que l'IA a exécuté et ce que j'ai vérifié moi-même avec curl, Mailpit et les logs.

## Changement : envoyer aussi un SMS simulé (message dans les logs) quand une note est publiée, sans casser l'email, sans perdre la note si le SMS échoue, et sans lier la notation à un fournisseur

### Échange 1 — 19:58
Demande : « Voici l'énoncé de C2. Vérifie que C1 est poussé, puis analyse le code avant de modifier : où l'email est envoyé et où est le numéro de téléphone. »
Proposition : C1 est bien poussé (commit "C1"). L'email est envoyé dans SubmissionController.grade, après le UPDATE de la note. Le téléphone est déjà lu par la requête de grade() (st.phone), mais il n'est pas utilisé. Les 6 étudiants de démonstration ont un numéro.
Décision : gardé.
Pourquoi : il n'y a rien à changer dans la base ni dans la requête, et la note est enregistrée avant l'envoi, donc un échec après le UPDATE ne l'annule pas.
Vérification : j'ai relu grade() dans mon dépôt cloné et data.sql. Le commit C1 contient bien les 3 fichiers Java.

### Échange 2 — 20:02
Demande : « Le critère 3 dit que changer de fournisseur SMS ne doit pas obliger à modifier la notation. Comment le faire sans réorganiser le code ? Donne-moi les options. »
Proposition : (A) écrire le println du SMS directement dans grade(). (B) une petite interface SmsSender avec une implémentation LogSmsSender (le fournisseur simulé) ; grade() ne connaît que l'interface.
Décision : gardé B, refusé A.
Pourquoi : avec A, changer de fournisseur obligerait à modifier grade(), ce qui viole le critère 3. B ajoute 2 petits fichiers mais ne réorganise rien de l'existant : grade() reste au même endroit, avec seulement un champ et un bloc ajoutés. La consigne du module dit de ne modifier que les fichiers existants ; je considère que le critère 3 oblige ici à ajouter ces 2 fichiers, et je l'écris dans mes réponses.
Vérification : relecture du diff, seul SubmissionController.java est modifié, plus 2 nouveaux fichiers (SmsSender.java et LogSmsSender.java).

### Échange 3 — 20:08
Demande : « Implémente B. Le SMS doit être envoyé après l'email, avec le format de l'énoncé (virgule décimale). Si le SMS échoue, la note reste publiée. Si l'étudiant n'a pas de téléphone, on n'envoie rien. Ne change pas l'email. »
Proposition : une interface SmsSender (send(phone, message)), LogSmsSender qui affiche "[SMS] téléphone : message" dans les logs, et dans grade() un bloc après l'email : si le téléphone n'est pas vide, appel de smsSender.send dans un try/catch qui trace l'échec sans le propager. La note est affichée avec une virgule (14,4/20).
Décision : gardé.
Pourquoi : le try/catch garantit que le PUT répond 200 avec la note même en cas de panne. Le test de téléphone vide évite d'appeler le fournisseur avec rien.
Vérification faite par l'IA (avec des doublures de Spring, car Maven Central est bloqué dans son environnement) : 16 vérifications OK sur le vrai SubmissionController : cas normal (email 14.4/20 et SMS 14,4/20), format du log, panne simulée (réponse 200, UPDATE fait, email envoyé), téléphone absent ou vide. Le test échoue quand on retire le try/catch (l'exception remonte).
Vérification faite par moi : [à compléter après mes tests curl, voir le bilan].

## Bilan
- Fichiers modifiés :
  - SubmissionController.java : un champ SmsSender et un bloc après l'email qui envoie le SMS dans un try/catch.
  - SmsSender.java (nouveau) : interface que la notation utilise, pour ne pas dépendre d'un fournisseur.
  - LogSmsSender.java (nouveau) : fournisseur simulé, écrit "[SMS] ..." dans les logs.
- Propositions de l'IA refusées ou corrigées : 1 refusée (SMS écrit directement dans grade(), qui violait le critère 3).
- Refusées parce qu'elles réorganisaient le code : non. J'ai seulement ajouté 2 petits fichiers, justifiés par le critère 3.
- Tests faits par l'IA : compilation de la vraie classe avec doublures, 16 vérifications (cas normal, panne, téléphone absent).
- Tests faits par moi avec l'application lancée : [à compléter]
  - PUT /submissions/2/grade avec {"points": 16} : attendu grade 14.4 ; observé : [...]
  - logs de l'application : attendu "[SMS] +261 34 00 000 02 : Votre note pour « Tri à bulles » est disponible : 14,4/20." ; observé : [...]
  - Mailpit : attendu un email avec 14.4/20 ; observé : [...]
  - panne simulée (exception dans LogSmsSender.send) : attendu réponse 200, grade 14.4, log "SMS non envoyé", email reçu, GET /submissions/2 avec la note ; observé : [...]
- Ce que j'ai appris : [à écrire avec tes mots. Piste : l'énoncé me demande d'isoler le fournisseur SMS, alors que la notation, l'email et la base sont déjà mélangés dans une seule méthode ; il a fallu y ajouter un bloc de plus.]
- Difficultés rencontrées : [à écrire. Pistes : grade() fait beaucoup de choses (validation, base, calcul, email, SMS) ; si l'email échoue, le SMS n'est pas envoyé ; aucun test automatique.]