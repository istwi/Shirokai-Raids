# Saída e recompensas — 0.1.35-rewards.2

Validação em 29/11/2026 com Java 21, Minecraft 1.21.1, Fabric Loader 0.17.2,
Fabric API 0.116.6 e Cobblemon 1.8.3.

## Correções

A batalha de captura encerrada sem sucesso pausava a sessão e mantinha o jogador
na arena. Agora encerra a captura. O término da batalha individual contra o boss
também solicita a recuperação do retorno, desde que o boss ainda não tenha sido
vencido. A vitória global conserva seu fluxo de animação e captura.

O retorno confirmado preserva dimensão, coordenadas e orientação anteriores,
remove as pokébolas temporárias, desbloqueia o inventário e acorda a entrega de
recompensas modulares. As recompensas legadas voltam a tentar a entrega a cada
cinco segundos quando faltou espaço. Os recibos continuam evitando duplicação.
Destino inseguro ou teleporte recusado mantém a recuperação pendente, conforme
as proteções já existentes, sem descartar a origem salva.

As regras de premiação não foram alteradas: os prêmios são sorteados quando o
boss é derrotado, conforme contribuição, ranking e configuração. Fim de tempo
sem vitória não cria uma nova premiação. A saída não descarta os prêmios já ganhos.
Moedas continuam usando a integração de economia; itens vão ao inventário.

## Resultados

- `./gradlew build`: 192 testes JUnit aprovados, sem falhas ou testes ignorados.
- Verificador do JAR aprovado; versão 0.1.35-rewards.2 e classes Java 21.
- Oito cenários de saída: **72 verificações aprovadas**.
- Recuperação de spawn/retorno: **50 verificações aprovadas**.
- Recuperação de recibos: **18 verificações aprovadas**.
- Participante que saiu antes da vitória: **11 verificações adicionais aprovadas**.
  O teste conserva seu dano após a derrota individual, aciona a premiação normal
  da vitória global e confirma os itens no inventário do jogador que já retornou.

Os oito cenários exercitam o ramo de sucesso da captura, prazo da captura,
batalha de captura encerrada, falta de pokébolas, `/raid sair`, batalha individual
contra o boss encerrada, prazo da raid e inventário cheio. Em cada um são
verificados retorno exato, orientação, limpeza de captura e entrega dos itens
modulares e legados uma única vez. O caso de inventário cheio aguarda tentativas
sem espaço, libera slots e confirma a entrega posterior.

O teste de sucesso aciona o resultado utilizado pelo callback de captura; não
lança uma pokébola para validar a chance aleatória nem a inserção do Pokémon no
PC. As batalhas usam o Cobblemon real, com `battle.stop()` para exercitar o ramo
de encerramento individual. São jogadores simulados em servidor Fabric real,
sem clientes Minecraft conectados. Não há dependência do CRZQuiz nesses cenários.

Evidências: [resultados JSON](exit-rewards-results.json).

## Repetir no ambiente de testes preparado

Com o servidor descartável previamente preparado pelos scripts do projeto e a
EULA aceita para esse servidor:

```sh
./gradlew build
SHIROKAI_INTEGRATION_MODE=exitrewards bash scripts/run-teleport-integration.sh
```

O controlador cria outro mundo de testes. A fixture é distribuída apenas em
`build/integration/` e não deve ser instalada no servidor de produção.
