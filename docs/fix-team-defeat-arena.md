# Permanência na arena após derrota individual

Base: `fix/raid-return-recovery` (`69a5ae9`), a branch com a correção mais recente.
Versão: `0.1.35-inventory.10`.

Uma batalha individual encerrada com o boss ainda vivo não marca mais o participante
como reconectando. A equipe pode permanecer desmaiada na arena e ser curada ali.
O dano já registrado permanece e o jogador pode desafiar novamente após curar.

Na fase de captura, o encerramento da batalha pausa somente a batalha: mantém a
sessão, o prazo original e as Poké Bolas restantes. Depois de curar, o jogador pode
selecionar um Pokémon saudável e retomar. Sair, desconectar e expirar o tempo
continuam usando o fluxo de retorno existente.

A integração `ExitRewardsIntegration` verifica derrota com a equipe sem HP,
permanência na arena, ausência de retorno pendente, cura e saída explícita nas
fases de combate e captura. A integração requer um servidor Fabric preparado;
compilar a fixture não equivale a executá-la.

Validação executada: `gradlew test build` concluído; 192 testes, zero falhas,
zero ignorados. Fixture de integração compilada; execução no Minecraft não
realizada (servidor de testes preparado indisponível neste ambiente).
`verify_jar.py` validou o artefato de produção.
