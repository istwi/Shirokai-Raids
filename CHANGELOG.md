# Alterações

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
