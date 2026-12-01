# Raid: testes de queda e desconexão — 01/12/2026

**Resultado: 14 cenários aprovados, 847 verificações, nenhuma perda ou duplicação
reproduzida nos inventários conferidos.** Foram executadas **11 interrupções reais
com SIGKILL**, seguidas de novo processo do servidor usando os mesmos arquivos.

Versão testada: **Zorykai-Raids-0.1.35-inventory.1-fabric-1.21.1.jar**.
SHA-256: `aa200441c0dfa73ae451777b0b2692dbda18dbf3c83426271ecbaa5bf246ce2c`.
O JAR de produção permaneceu intacto. As pausas controladas pertencem a uma fixture
separada, carregada apenas nos servidores descartáveis.

## Cenários

| Cenário | Verificações | Resultado |
| --- | ---: | --- |
| Queda antes de salvar o inventário guardado | 44 | Aprovado |
| Queda após salvar o inventário guardado | 44 | Aprovado |
| Queda após escrever o NBT temporário da entrada, antes da troca do arquivo | 44 | Aprovado |
| Queda antes de salvar a restauração dos originais | 44 | Aprovado |
| Queda após salvar a restauração dos originais | 44 | Aprovado |
| Queda após escrever o NBT temporário da restauração | 44 | Aprovado |
| Queda antes de salvar a devolução dos itens extras | 44 | Aprovado |
| Queda após salvar a devolução dos itens extras | 44 | Aprovado |
| Inventário cheio: queda após guardar os itens | 177 | Aprovado |
| Inventário cheio: queda após restaurar os itens | 177 | Aprovado |
| Queda com sessão de captura aberta e pokébolas temporárias | 44 | Aprovado |
| Saída normal do cliente dentro da raid e reconexão | 32 | Aprovado |
| Interrupção abrupta do cliente dentro da raid e reconexão | 32 | Aprovado |
| Saída com captura aberta e reconexão | 33 | Aprovado |

## Como foi executado

O cliente de protocolo local se conectou como `CrashAudit`, completando login,
teleportes e desconexões pelo caminho real de rede do Minecraft. Não foram
chamados eventos de saída fictícios nem reutilizados objetos de jogador na
reconexão. Os perfis são de teste e usam autenticação offline apenas na interface
local do servidor descartável.

O teste preenche o inventário, configura piso seguro, reserva os prêmios do teste
e executa o comando real `/raid entrar`. Mixins exclusivos da fixture pausam a
thread do servidor no ponto escolhido. O controlador confirma o PID/grupo do
processo do teste e usa SIGKILL: não chama `/stop` nem permite o salvamento normal
de encerramento. O código de saída `-9` está em cada resultado de queda.

Depois, outro processo abre o mesmo mundo e o cliente reconecta. O mod de produção
é responsável por restaurar o inventário e liberar os prêmios. O arquivo com os
itens esperados é usado somente para comparação; não é copiado para o inventário
do jogador ou para o playerdata durante a recuperação.

Cada caso verifica novas reconexões após a recuperação para procurar duplicação
ou repetição da restauração. As desconexões normais e abruptas também passam pelos
callbacks reais de saída, salvamento do playerdata e novo login.

Os pontos `temp_written` interrompem o processo depois de `NbtIo.writeCompressed`
escrever o arquivo temporário do playerdata e antes da substituição do arquivo
principal. Isso testa uma janela que não aparece num reinício normal com `/stop`.

## O que foi conferido

- Itens nos mesmos slots, seleção da hotbar, armadura e mão secundária.
- Nome e durabilidade da espada, nome e desgaste das botas e desgaste do escudo.
- Shulker com conteúdo: 11 diamantes e 5 maçãs douradas encantadas.
- Coordenadas originais e orientação do jogador após o retorno.
- Sete esmeraldas extras, quando já haviam sido salvas dentro da arena.
- Recompensas reservadas no teste: dois diamantes e três maçãs, entregues uma vez.
- Remoção das pokébolas temporárias e encerramento da sessão privada de captura.
- Finalização do snapshot somente após restauração e entrega dos itens extras.

A comparação usa os componentes completos dos ItemStacks, não apenas o nome ou
número de itens. Os conteúdos da shulker fazem parte dessa comparação.

No inventário cheio, foram restauradas primeiro **36 pilhas de 64 pedras**.
Os prêmios ficaram pendentes. O controlador do teste então removeu
intencionalmente três pilhas para abrir espaço, simulando a liberação de slots;
as recompensas e os extras chegaram sem substituir os demais itens originais.
Essa remoção é uma ação da fixture, não uma operação do mod de produção.

## Ambiente

Minecraft1.21.1, Java21.0.13, Fabric Loader0.17.2, Fabric API0.116.6+1.21.1,
Cobblemon1.8.3+1.21.1 e o JAR exato da Raid indicado acima. Esta rodada isolou a
persistência da Raid; não carregou novamente o pacote completo dos demais mods.
As verificações anteriores do pacote completo estão no relatório de auditoria
separado de 01/12/2026.

O cliente simplificado ignora receitas e metadados visuais personalizados do
Cobblemon, pois não renderiza o mundo. Login, inventário, confirmação de teleporte,
keepalive e encerramento de conexão continuam funcionando normalmente. Os pilotos
iniciais expuseram uma limitação no decodificador de receitas do cliente; ela foi
corrigida na ferramenta de teste, e a saída normal foi repetida com o cliente limpo.
Alguns pilotos combinaram perda do cliente com a queda forçada do servidor; os
inventários também foram recuperados nesses casos.

## Evidências e limites

`RESULTADOS.json` reúne os pontos, verificações, PID do processo interrompido e
códigos de saída. `evidence/` contém logs, referência NBT dos itens originais e
resultados de cada caso. `reproduction/` contém o controlador, cliente e mixins da
fixture, com caminhos do ambiente Cloud; requer os mesmos JARs/fontes/cache e não
é instalador para produção. Nunca instale essas fixtures no servidor dos jogadores.

Os testes simulam **queda do processo do servidor**, não perda de energia, falha
física de armazenamento, corrupção arbitrária de arquivos ou rollback manual de
backups. Não abrangem todo instante possível da escrita dos journals de prêmios,
todas as combinações de mods, mudanças de versão, autenticação ou cliente gráfico.
A sessão de captura é real, mas sua autorização e os prêmios são criados pela
fixture para atingir rapidamente a janela de teste; não foi necessário derrotar
o boss novamente em cada execução.

Não foi reproduzida perda ou duplicação nesses cenários. Isso não constitui
promessa de ausência de qualquer falha fora das condições exercitadas.
