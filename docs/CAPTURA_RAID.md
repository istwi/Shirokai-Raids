# Entrada, captura privada e retorno automático

## Entrada com inventário guardado

Use `/raid entrar` ou o botão de entrada com seus itens normalmente. O mod guarda
os 36 slots principais, armadura, mão secundária e slot selecionado no playerdata,
confirma o salvamento e só então permite entrar com o inventário vazio. Coloque o
item do cursor em um slot antes de entrar. Acessórios de outros mods não são
movidos pelo sistema de inventário vanilla.

Ao sair, os itens originais voltam aos mesmos slots, com os componentes, nomes e
durabilidade preservados. Depois são entregues as recompensas já ganhas. Se não
houver espaço, a fila mantém os prêmios pendentes e tenta novamente. Itens extras
recebidos na arena também ficam guardados se não couberem; não substituem os
itens originais. Apenas as pokébolas temporárias da raid são descartadas.

O backup acompanha desconexão e respawn e é recuperado após reinício. Falhas de
salvamento mantêm os dados pendentes e impedem liberar uma entrada ou restauração
sem confirmação. Não remova ou rebaixe o mod enquanto houver inventários guardados.
O backup legado das versões antigas continua sendo recuperado separadamente.

Coleta, crafting, manipulação do inventário e troca manual de itens dos Pokémon
continuam bloqueados durante a participação. Efeitos e consumo de itens da equipe
Pokémon seguem as regras do Cobblemon e dos mods instalados.

Caminhar até a arena não inscreve o jogador nem guarda seu inventário. A entrada
como participante usa o comando/menu. Acessórios e menus de outros mods precisam
ser verificados com os mods presentes no servidor.

## Quem ganha a captura

A lista é fechada no instante da vitória: precisa estar online, vivo, dentro da arena, ter entrado na raid e ter causado dano efetivo positivo. Quem estava offline, fora da área ou já havia saído não recebe oportunidade futura. O ranking global determina as bolas, mesmo que alguma posição pertença a um jogador ausente; as posições não são redistribuídas.

| Posição por dano | Bolas |
| --- | --- |
| 1º | 5 |
| 2º e 3º | 3 |
| Demais elegíveis | 1 |

Empates usam UUID como critério determinístico. Cada jogador recebe uma cópia privada: espécie, forma, nível e shiny do boss, com os demais atributos gerados normalmente, sem o HP global nem o multiplicador de dano da raid. O boss de combate continua impossível de capturar.

## Batalha nativa: dois minutos

Ao terminar o combate coletivo, o servidor mostra a cópia exclusiva na arena, com contorno brilhante e nome de captura. Envie seu Pokémon, mire na cópia e pressione R para iniciar a batalha Cobblemon normal. Não há início automático. Uma BossBar exclusiva mostra o tempo e as bolas restantes antes e durante a batalha. É preciso ter pelo menos um Pokémon em condições de lutar. Movimentos, trocas, PP, dano e status seguem as regras normais. Não há cura automática da equipe. Preparar a nova batalha não reinicia o relógio.

O prazo é fixo: **120 segundos desde a derrota do boss**. Ao terminar, a batalha é encerrada e o alvo e as bolas temporárias são removidos. Capturar, fugir, perder a batalha, sair da área, morrer, desconectar ou usar `/raid sair` também encerra a oportunidade. Não existe `/raid capturar`, retomada após reconexão ou captura pendente. Reiniciar o servidor encerra as oportunidades restantes.

As bolas são vinculadas à sua sessão e ao seu alvo. Há um projétil por vez e os lançamentos respeitam o turno de captura nativo. Cada lançamento efetivo gasta uma tentativa, inclusive se errar o alvo. Não há reembolso de bolas erradas. A animação e a inserção do Pokémon na equipe/PC usam o Cobblemon. Falhas também fazem os três shakes; o resultado é visualizado antes da limpeza normal, com pequena espera final, sempre respeitando o limite de dois minutos. O chat distingue captura bem-sucedida, bolas esgotadas, tempo esgotado, saída e fim da batalha sem captura.

A chance padrão é **25% por lançamento nas raids comuns** (normal, rara e épica) e **5% nas especiais/lendárias** (lendária e suprema, incluindo a 20ª raid do catálogo), substituindo o resultado nativo nesta fase: HP/status/captura crítica não aumentam essa chance fixa. Cinco tentativas representam aproximadamente 76,3% nas comuns e 22,6% nas especiais de chance de ao menos um sucesso. A batalha permite enfraquecer e aplicar status normalmente, mas eles não alteram a probabilidade configurada nesta implementação.

Um sucesso é reservado antes da animação terminar, para impedir repetição. Uma desconexão, saída, término do prazo ou interrupção nessa janela pode encerrar a oportunidade sem entregar o Pokémon. Não há transação atômica entre os arquivos da raid e os do Cobblemon.

## Retorno após dez minutos

O servidor registra um prazo fixo de **600 segundos após a vitória** para os participantes daquele evento. Quem ainda estiver dentro da arena ao vencer o prazo volta à posição, dimensão e orientação salvas na entrada. A regra limpa participantes remanescentes, inclusive AFK; movimentar-se dentro da arena não renova o prazo.

O prazo não começa ao terminar a captura e não depende do horário de reconexão. Ficar offline não o reinicia: ao voltar dentro da arena após o limite, o jogador é retornado. Quem já está fora da área não é teleportado à força. Mortos aguardam respawn; dimensão de origem indisponível impede o retorno até ser restaurada. `/raid sair` permite retorno antes e encerra o registro desse evento.

## Configuração e teste

Em `config/shirokai-raids/config.json`, `capture.enabled`, `firstPlaceBalls`, `podiumBalls`, `participantBalls` e `normalChancePerThrow`/`specialChancePerThrow` controlam habilitação, quantidades (1–64) e chance (maior que zero e até 1). `durationSeconds` deve permanecer em `120`; o retorno é fixo em dez minutos. O campo antigo `chancePerThrow` não define mais a probabilidade; configurações antigas recebem os novos padrões automaticamente. Alterações valem para novas vitórias; direitos de captura já concedidos mantêm a chance persistida. Use `/raidadmin reload` fora de uma raid ativa. Mensagens estão em `messages.json`, nas chaves `captura.*` e `raid.inventario_vazio`/`raid.retorno_automatico`.

O teste `bash scripts/run-capture-integration.sh` usa servidor dedicado descartável e requer a EULA aceita explicitamente. Exercita batalhas privadas, cálculo/armazenamento nativo, elegibilidade, limpeza seletiva e os limites de tempo com avanço controlado do relógio da verificação. Não representa clientes humanos nem ensaio de capacidade para 100 jogadores.

## Local de entrada

Use `/raidadmin setspawn` no local do boss e `/raidadmin setentrada` no destino desejado para os jogadores. O ponto de entrada conserva coordenadas exatas, dimensão, yaw e pitch. Defina-o sobre piso sólido e com espaço livre, sem uma raid ativa. Se ficar bloqueado ou fora da borda, o teleporte é recusado sem mover o jogador nem registrar uma nova entrada. Não há fallback silencioso para perto do boss quando um ponto personalizado está configurado.

O ponto pode estar fora da arena ou em outra dimensão existente, mas só é possível desafiar o boss e receber captura estando dentro da arena na vitória. Posicioná-lo longe não aumenta `arenaRadius`. Sem ponto configurado, a busca segura perto do boss permanece como compatibilidade. `/raid lobby` e `/raidadmin setlobby` foram removidos; a configuração antiga de lobby não é usada como entrada automaticamente.

As mensagens novas são `captura.nome`, `captura.bossbar`, `captura.sucesso`, `captura.esgotadas`, `captura.tempo_esgotado`, `captura.saiu`, `captura.derrota`, `captura.cancelada` e `entrada.*`. Chaves omitidas no JSON personalizado usam os padrões do mod.

## Visual Shirokai

O boss usa contorno vermelho; cada cópia privada usa contorno ciano. A BossBar vermelha do boss mostra nome, vida e tempo com o tema SHIROKAI. Captura e agendamento têm títulos próprios no mesmo estilo.

Na vitória, participantes presentes recebem título/subtítulo (`vitoria.titulo` e `vitoria.subtitulo` em `messages.json`). A explosão visual usa fogos e end rods, sem dano nem quebra de blocos. O anúncio antigo de recompensas no chat não é enviado.

O prefixo de chat fica em `chat.prefixo`. Somente valores idênticos aos padrões antigos são atualizados em memória ao carregar; personalizações são mantidas e o arquivo não é sobrescrito. O sufixo legado `— World Boss` dos nomes é apresentado como `— Raid`.

## Transição de vitória — 0.1.19-dev

O combate termina e a vitória é persistida imediatamente. O boss permanece visualmente por cerca de 1,5 segundo, contrai e recolhe partículas; depois desaparece com um clarão e explosão mais suave. Uma breve pausa com partículas ciano antecede a revelação das cópias, por volta de três segundos após a vitória (60 ticks em 20 TPS). O tempo pode alongar em servidor com TPS baixo.

A arena mantém seu ticket durante o efeito. O boss derrotado fica protegido e não aceita novos desafios nem capturas. A BossBar temporária de vitória dá retorno durante a espera; ao revelar, cada jogador elegível recebe sua cópia e BossBar privada. Cancelar ou encerrar o servidor limpa boss, barra, ticket e direitos ainda não iniciados.

Os dois minutos continuam contados desde a vitória, incluindo a transição. A introdução usa o tempo efetivamente restante (aproximadamente 1min57s num servidor a 20 TPS), sem informar chance por bola. A chance configurada de captura não foi alterada. Sair ou desconectar durante a espera remove a chance e reconectar não a recupera. Direitos que expirem antes da revelação são encerrados sem criar cópia.

Chat e BossBars passam a usar somente RAID. Valores iguais aos padrões antigos de SHIROKAI em `messages.json` são atualizados em memória; não é necessário apagar a configuração. Textos personalizados são preservados. O título do menu administrativo continua com a identidade do servidor.

### PC, healer e proteção da arena

Participantes podem usar os blocos PC e máquina de cura do Cobblemon fora de
batalhas e da fase individual de captura. As restrições nativas do Cobblemon e
as permissões de outros mods continuam valendo. Recuperações pendentes de
inventário antigo continuam bloqueadas. Baús, outros blocos, coleta e manipulação
de itens continuam protegidos.

Tentativas de quebrar blocos durante a participação continuam bloqueadas no
servidor. O servidor confirma a sequência de previsão e reenvia o bloco ao cliente,
para evitar blocos visualmente removidos até sair/voltar à arena.
