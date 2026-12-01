# Origem e consolidação da versão 0.1.35

A versão selecionada foi `Zorykai-Raids-0.1.35-rewards.1-fabric-1.21.1.jar`,
da branch `fix/raid-rewards-035`, commit
`1d93c22f2f9f2309e530630aa26929b2c5d4b426`.

Antes desta organização, a raiz declarava 0.1.20-guard.1. As distribuições mais
recentes eram guardadas em ZIPs e JARs, e seu processo de montagem preservava
classes de versões anteriores mediante remendos de bytecode. Apenas promover a
branch para `main` deixaria o código da raiz desatualizado.

A consolidação usou:

1. Os fontes, testes e ferramentas distribuídos no ZIP da 0.1.34.
2. A distribuição 0.1.35 escolhida, para recuperar as classes e os métodos que
   estavam ausentes ou desatualizados nos fontes, com os mapeamentos oficiais
   Minecraft 1.21.1 usados pelo projeto.
3. Correção dos artefatos da recuperação de fonte: tipos genéricos, nomes de
   variáveis locais e estruturas de concatenação, sem renomear os IDs ou APIs.
4. Formatação uniforme com Google Java Format 1.24.0 e execução dos testes.

A comparação entre o JAR original e o recompilado confirmou os mesmos 154 nomes
de classes e os mesmos campos e métodos não sintéticos, incluindo descritores
e modificadores de acesso. Isso verifica a estrutura e compatibilidade de API;
não significa identidade byte a byte nem prova equivalência de todo comportamento.
Os cenários executados estão documentados em `VALIDACAO.md`.

O JAR original intacto e seu SHA-256 estão no commit `5cfd7b2`, em `releases/`.
A árvore atual distribui `0.1.35-inventory.1`, incluindo as correções de saída e o inventário guardado. O produto de uma nova
compilação fica em `build/libs/`; informações de depuração, ordem de constantes
e outras diferenças de compilação podem produzir um hash diferente.

Foi preservado um Git bundle completo, verificado, antes da remoção das branches.
A limpeza remove versões antigas da árvore atual; não reescreve o histórico
nem altera as tags já existentes.
