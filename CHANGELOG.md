# Alterações

## 0.1.35-inventory.9

- Recupera retornos pendentes em locais seguros próximos da origem ou no spawn e permite concluir a recuperação onde o jogador já está seguro fora da arena.
- Retoma o salvamento após um teleporte confirmado e preserva o inventário e a origem quando há falha de gravação.
- Reconhece a autenticação no EasyAuth atual e nas versões que usam a interface PlayerAuth anterior.
- Exibe **Recuperar retorno** no menu /raid enquanto a próxima entrada aguarda a recuperação.

## 0.1.35-inventory.1

- Entrada com itens: inventário principal, hotbar, armadura e mão secundária ficam guardados em playerdata.
- A arena é acessada com os slots vazios, sem exigir guardar os itens manualmente.
- Saída restaura slots e componentes originais antes dos prêmios.
- Inventário e marcador de restauração são salvos e conferidos juntos para evitar duplicação em retomadas.
- Itens extras que não cabem permanecem pendentes até haver espaço.
- Recuperação testada com falhas de disco, recarga de playerdata, respawn e reinício real do servidor.

## 0.1.35-rewards.2

- Retorno automático ao terminar a batalha individual contra o boss, preservando o dano registrado.
- Derrota na captura encerra a sessão em vez de pausar o jogador na arena.
- A saída acorda a fila de recompensas modulares imediatamente.
- Recompensas legadas voltam a tentar a entrega quando falta espaço no inventário.
- Regras existentes de sorteio, dano, ranking e vitória preservadas.
- Cenários nativos de retorno e entrega sem depender do CRZQuiz.

## 0.1.35-rewards.1

- Processamento da fila de recompensas após sair da raid.
- Limite conjunto de duas recompensas físicas por jogador/raid.
- Quantidade de itens e fragmentos reduzida pela metade, arredondada para cima.
- Configuração opcional com chances de drops reduzidas em `examples/`.
- Código atual consolidado na raiz, incluindo autenticação e recuperação de retorno.
- Compilação direta sem remendar JARs de versões anteriores.
- Estrutura Java formatada de maneira consistente; distribuições antigas removidas
  da árvore atual do repositório.

O histórico anterior continua disponível nos commits do Git e no backup
feito antes da consolidação. A versão e os identificadores técnicos foram mantidos.
