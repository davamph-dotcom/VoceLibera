# Changelog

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
