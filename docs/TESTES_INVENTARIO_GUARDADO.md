# Inventário guardado — 0.1.35-inventory.1

Testes em 01/12/2026, Java 21, Minecraft 1.21.1, Fabric Loader 0.17.2,
Fabric API 0.116.6 e Cobblemon 1.8.3.

## Comportamento

`/raid entrar` aceita inventário ocupado. Os 36 slots principais, armadura,
mão secundária e seleção da hotbar são guardados no playerdata. O inventário
vazio e o backup são salvos juntos e conferidos antes do teleporte.
O item no cursor precisa estar em um slot; acessórios de outros mods não são
movidos pelo sistema de inventário vanilla.

Na saída, o retorno recupera os slots originais com seus componentes antes de
liberar as recompensas. Itens extras não substituem os originais: se não couberem,
ficam no backup pendente até haver espaço. Recompensas continuam na fila existente.
As regras de dano, ranking, sorteio e vitória não mudaram.

A marca de restauração é salva com o inventário, impedindo restaurar os mesmos
originais duas vezes após recarga. O backup ativo acompanha o respawn e fica no
playerdata durante desconexão ou reinício. Falha de salvamento preserva o backup
e mantém a recuperação pendente. O formato legado permanece separado.

## Resultados

**192 testes JUnit aprovados**, sem falhas ou testes ignorados.
**201 verificações nativas aprovadas**, distribuídas em:

| Cenário | Verificações |
| --- | ---: |
| Armazenamento, falhas de disco e comandos reais | 30 |
| Novo processo do servidor, recarga e respawn | 5 |
| Oito saídas com inventário pessoal guardado e prêmios | 98 |
| Recibos de recompensas | 18 |
| Retorno e recuperação de spawn | 50 |

O armazenamento testa itens com nome e durabilidade, armadura, escudo, seleção
da hotbar, cursor ocupado, entrada duplicada, snapshot inválido, inventário cheio,
extras pendentes e repetição da restauração. Falhas reais de acesso ao diretório
`playerdata` são injetadas na entrada e na restauração para conferir a recuperação.

O comando real `/raid entrar` é executado com itens e conferido na arena com todos
os slots vazios. `/raid sair` confirma origem e slots restaurados. Uma segunda
execução do servidor, com o mesmo mundo, carrega o backup ativo deixado em disco,
restaura o inventário e verifica recarga após a marca de restauração. O teste de
respawn usa `ServerPlayer.restoreFrom` para exercitar o mixin vanilla.

Os oito cenários são sucesso da captura, prazo da captura, batalha de captura
encerrada, fim das pokébolas, saída manual, derrota individual contra o boss,
prazo da raid e inventário original cheio. A derrota individual mantém o dano;
a premiação normal da vitória global ainda entrega os itens ao jogador que saiu.

Os testes usam jogadores simulados no servidor Fabric/Cobblemon real. O ramo de
sucesso é acionado pelo resultado usado pelo callback; a chance aleatória e a
inserção do Pokémon no PC não são testadas aqui. Encerramentos de batalha usam
`battle.stop()`. Não foram conectados clientes reais nem testadas todas as
combinações de mods de acessórios ou proteção.

Evidências: [resultados JSON](inventory-validation.json).

## Repetir

Com JDK 21 e o servidor descartável preparado pelos scripts do projeto, com sua
EULA previamente aceita:

```sh
./gradlew build
python3 scripts/verify_jar.py --version 0.1.35-inventory.1
SHIROKAI_INTEGRATION_MODE=sessioninventory bash scripts/run-teleport-integration.sh
SHIROKAI_INTEGRATION_MODE=exitinventory bash scripts/run-teleport-integration.sh
```

O modo `sessioninventory` executa o mesmo mundo duas vezes, validando também a
retomada. A fixture fica apenas em `build/integration/`; o JAR de produção não
contém as classes de teste. Não remova nem rebaixe o mod enquanto houver
inventários guardados.
