# Zorykai Raids

Mod de raids cooperativas para **Minecraft 1.21.1**, **Fabric**, **Java 21** e
**Cobblemon 1.8.3**. Versão atual **0.1.35-inventory.9**.

[Baixar o JAR](releases/Zorykai-Raids-0.1.35-inventory.9-fabric-1.21.1.jar) ·
[Checksum](releases/SHA256SUMS) · [Validação](docs/VALIDACAO.md) ·
[Testes de queda e desconexão](docs/tests/2026-12-01-crash/RELATORIO.md)

## Instalar ou atualizar

1. Faça backup do mundo e de `config/shirokai-raids/`.
2. Pare o servidor e substitua o JAR antigo pelo arquivo desta versão.
3. Mantenha somente uma versão do mod em `mods/`, junto com Fabric API e Cobblemon.
4. Reinicie e confira o console antes de liberar o acesso aos jogadores.

O nome visual é Zorykai. IDs, comandos, permissões, pacotes e caminhos técnicos
continuam usando os nomes originais para preservar as integrações.
Não apague o estado ou os recibos de recompensas durante uma atualização.

## Uso

- `/raid`: abre o painel de informações da raid.
- Pelo menu `/raid`, o jogador entra ou sai da arena, consulta registros, resgata recompensas e vota quando houver votação ativa.
- `/raidadmin`: painel administrativo; a equipe precisa das permissões apropriadas.
- `/raidadmin setspawn`: configura a arena; `/raidadmin setentrada` define sua entrada.
- `/raidadmin iniciar <boss>` e `/raidadmin parar`: controle manual.

Consulte [permissões](docs/PERMISSOES.md), [configuração](docs/PERSONALIZACAO.md),
[recompensas](docs/RECOMPENSAS_MODULARES.md) e [captura](docs/CAPTURA_RAID.md)
para as opções completas. Comandos executados no console não usam `/`.

## Comportamento da versão 0.1.35

A versão conserva os eventos, a captura privada, os controles automáticos,
a autenticação e a recuperação de retorno das distribuições anteriores.
A saída por captura concluída, derrota individual, prazo ou comando devolve o jogador
ao local salvo antes da entrada. Ao entrar, os itens normais ficam guardados e a
arena é acessada com o inventário vazio. Na saída, os slots, armadura e mão secundária
são restaurados antes de entregar os prêmios já ganhos.
Se faltar espaço, a entrega fica pendente e tenta novamente.
Sair antes do fim mantém o dano registrado para a premiação quando o boss for derrotado.

Se o destino salvo estiver indisponível, a recuperação procura um local seguro nas proximidades e depois entre os spawns disponíveis. Quem já está em um local seguro fora da arena pode concluir a recuperação ali. O menu `/raid` mostra **Recuperar retorno** enquanto houver uma saída pendente. A próxima entrada é liberada depois de confirmar o inventário e a posição no arquivo do jogador. Uma falha de gravação aparece no console com a etapa que falhou.

Itens e fragmentos têm a quantidade reduzida pela metade, arredondada para cima,
e no máximo duas recompensas físicas são reservadas por jogador/raid,
considerando também os drops legados. Moedas não ocupam essas duas posições.
Recibos persistidos continuam protegendo contra reenvio de recompensas.

Os exemplos de redução adicional das **chances** estão em
[`examples/drops-reduzidos/rewards-v2/`](examples/drops-reduzidos/rewards-v2/).
Esses arquivos são a configuração publicada junto desta versão, não uma alteração
automática das configurações de um servidor existente. Compare os valores e
faça backup antes de adotá-los.

## Compilar a partir do código

Com JDK 21 completo:

```sh
./gradlew clean build
python3 scripts/verify_jar.py --version 0.1.35-inventory.9
```

No Windows, use `gradlew.bat clean build`. O resultado fica em:

```text
build/libs/Zorykai-Raids-0.1.35-inventory.9-fabric-1.21.1.jar
```

A compilação usa diretamente `src/` e não depende de JARs de versões antigas.
As fixtures de integração ficam em `build/integration/`, fora do mod distribuível.

## Organização

- `src/main/`: código e recursos do mod atual.
- `src/test/`: testes Java, incluindo as regras específicas da 0.1.35.
- `src/integration/`: cenários de servidor descartável.
- `scripts/` e `tools/`: verificadores e controladores de testes.
- `docs/`: operação, arquitetura e resultados de validação.
- `examples/`: configurações opcionais publicadas com esta versão.
- `releases/`: somente o JAR atual e seu checksum.

A versão `0.1.35-inventory.1` guarda o inventário ao entrar e o restaura antes dos prêmios.
A distribuição original `0.1.35-rewards.1` permanece disponível no histórico Git.
Veja [origem do código](docs/ORIGEM_DO_CODIGO.md) e
[testes do inventário guardado](docs/TESTES_INVENTARIO_GUARDADO.md) e
[testes de saída e recompensas](docs/TESTES_SAIDA_RECOMPENSAS.md).
