# Changelog

## [2.3.1] - 2026-12-24

- Aggiornamenti OTA: sezione Aggiornamenti in Aspetto, controllo manuale via update.json, download con verifica SHA-256/package/firma e conferma Android (niente installazione silenziosa).


## [2.3.0] - 2026-12-21

- Failover principale + riserva nel Motore remoto: due configurazioni
  separate in Motore/Server, server principale (notebook) e server di
  riserva (telefono in modalità Server Android), ognuna con URL, token
  e pulsanti QR propri. La configurazione esistente resta il principale.
- Controllo breve health + capabilities (timeout 5 s) prima di test e
  separazione: il principale si prova sempre per primo e, se non
  risponde, si passa automaticamente alla riserva con avviso chiaro in
  interfaccia e registro. A ogni nuovo controllo il principale viene
  riprovato: appena torna raggiungibile si ritorna a lui.
- Server attivo sempre visibile in Home (Stato), Separa e Motore/Server,
  con ruolo (Principale/Riserva), indirizzo e motore reale
  (DirectML/CPU/Android). Il consenso privacy a ogni invio dichiara
  entrambi i server; avviso se il modello scelto non è scaricato sulla
  riserva. Unit test di failover aggiunti.


## [2.2.2] - 2026-12-21

- Avviso collegamento intelligente sotto il campo URL server remoto:
  verde rassicurante con indirizzo Tailscale (100.64–127.x o *.ts.net)
  o HTTPS, ambra per HTTP sulla rete di casa, rosso forte per HTTP
  verso internet. Aggiornamento live mentre si scrive l'URL, anche nel
  dialogo di consenso all'invio.


## [2.2.1] - 2026-12-21

- Fix modalità server Android: il server non si autoblocca più quando client remoto e server sono lo stesso telefono (prima ogni job remoto veniva rifiutato con "telefono server occupato in una separazione locale" anche senza separazioni in corso).
- Il rifiuto per telefono occupato avviene ora solo se una separazione locale o un benchmark sono davvero in corso.

## [2.2.0] - 2026-12-21

- Prima pubblicazione pubblica del codice sorgente su GitHub.
- Repository pubblicato con licenza GPL-3.0.
- Le prossime versioni saranno aggiunte qui a ogni aggiornamento.
