A versão atual é **0.1.35-inventory.1**. Consulte os [testes do inventário guardado](TESTES_INVENTARIO_GUARDADO.md) e os [testes de saída e recompensas](TESTES_SAIDA_RECOMPENSAS.md).

Este documento registra a validação anterior da consolidação 0.1.35-rewards.1.

# Validação da versão 0.1.35-rewards.1

Verificação realizada em 29/11/2026, Java 21, Minecraft 1.21.1,
Fabric Loader 0.17.2, Fabric API 0.116.6 e Cobblemon 1.8.3.

## Código e distribuição

- Compilação direta: `./gradlew clean build`.
- 192 testes JUnit passaram, sem falhas ou testes ignorados.
- `scripts/verify_jar.py --version 0.1.35-rewards.1`: metadados, Java 21,
  mixins e ausência de classes de teste no produto verificados.
- Comparação estrutural com a distribuição escolhida: mesmos 154 nomes de classes,
  campos e métodos não sintéticos, com os mesmos descritores e acessos.
- O JAR em `releases/` permanece o original, byte a byte; SHA-256 em `SHA256SUMS`.
  Uma recompilação não é declarada idêntica em bytecode ao original.

## Servidor Fabric com Cobblemon e jogadores simulados

- Controles automáticos: 31 verificações aprovadas, incluindo permissões,
  persistência da configuração e preservação de eventos em andamento.
- Retorno/spawn: 50 verificações aprovadas.
- Recuperação de recibos: 18 verificações aprovadas, incluindo entrega automática,
  prevenção de duplicação e preservação da incerteza quando falta comprovação.
  O teste foi atualizado para a política automática já presente no JAR 0.1.35.
- O cenário completo de captura não foi concluído: depende do mod externo
  CRZQuiz, ausente no ambiente (`ClassNotFoundException: CRZquizMod`).
  Não é contado como teste aprovado.

## Simulador de batalha

- Auditoria do Showdown oficial: 8 verificações aprovadas.
- Adaptador embarcado: 15 verificações aprovadas.
- Callbacks isolados: 8 verificações aprovadas.
- Motor real com hook: 6 verificações aprovadas.
- Três sessões Showdown reais com coordenador Java: entrada tardia, PP,
  replay, saída isolada, HP global, overkill e encerramento único aprovados.

Não foram usados clientes Minecraft reais. Não foram medidos 100 jogadores,
integração Java/Graal em produção ou compatibilidade com todos os mods externos.
A comparação de API e os cenários acima não provam equivalência de todo comportamento.

## Limpeza do repositório

O histórico e as tags são preservados. O backup anterior à limpeza foi salvo
em Git bundle completo e verificado fora da árvore publicada.
A árvore atual guarda apenas a distribuição selecionada em `releases/`.
