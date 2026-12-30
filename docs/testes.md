# Testes e limites

Medidos em 27/12/2026, no Galaxy A32 real e no PC. Boa parte da fala dos testes foi tocada pelo próprio alto-falante do celular, um caso mais difícil que o uso normal.

| O que foi testado | Resultado |
|---|---|
| Ligação PC e celular (pareamento, sincronização, ordens) | 50 verificações, nenhuma falha |
| "Winee On" e "Winee Off" no celular | 9 de 9 na primeira rodada; em outra rodada, 1 "Winee On" em 5 não foi ouvido |
| Conversa comum ativando "Winee On" (30/12/2026) | Em 5071 trechos de fala brasileira gravada: 9 ativações com a regra antiga, nenhuma com a nova. No A32, pelo ar: 18 reproduções desses trechos, nenhuma ativação |
| Comandos certos com a regra nova | 59 de 61 em gravações; com som de sala simulado, 169 de 181 |
| "Para!" enquanto ela fala, no celular (27/12/2026) | 4 de 4, dito até duas vezes |
| "Para!" por cima da voz dela, no alto-falante do celular (30/12/2026) | Cerca de 4 em 10 na primeira tentativa |
| "Para" e "Winee, para" no A32 com ela falando em outro aparelho | Som direto: 5 de 5. Pelo ar: 7 de 10 |
| Quem falou, com frases gravadas, no A32 | Uma voz ensinada e outra desconhecida: 42 de 42 certas, em 1 a 2 segundos. Os limites foram ajustados com essas mesmas vozes, e nenhuma foi ao vivo |
| "Parar" ou "Pode parar" | 1 de 3 |
| Ela dizer "para" numa história e se interromper | Não aconteceu, em cerca de 15 vezes |
| Aplicativo derrubado de propósito | Voltou sozinho em 5 segundos, ouvindo |
| Microfone bloqueado de propósito por alguns minutos | O vigia percebeu e reiniciou a escuta em cerca de 8 minutos |
| "Winee Ative" e "Winee Desative" no aplicativo | Vozes sintéticas naturais, com e sem ruído: 15 de 15; nenhum engano em 17 outras frases. Pelo ar, no A32: 4 de 4. Uma voz robótica lenta falhou às vezes com ruído |
| Timer do aplicativo, com ele fechado | Tocou na hora, com o som de alarme |
| Tela de descanso, ao receber "Winee On" e ao responder | Voltou à tela normal nos dois casos |
| Celular reiniciado | Abriu sozinha em cerca de 2 minutos |
| Timer de 20 segundos no A32 | Tocou menos de um décimo de segundo depois da hora |
| Timer com Wi-Fi e dados desligados | Tocou na hora e avisou com a voz do próprio Android |
| Modo Noturno no A32: a mesma pergunta sem e com o nome | Sem o nome, ficou em silêncio. Com "Winee", respondeu a hora certa |
| Timer com o Modo Noturno ligado | Tocou e avisou por voz |
| Listas por voz | 16 casos de adicionar, ver, tirar e esvaziar, sem falhas; no A32, o item chegou e saiu do Obsidian |
| PIN falado no A32, com um PC simulado | Errado: avisou e nada foi feito. Certo: executou uma vez. O número não aparece no registro |
| Trocar quem ouve e quem fala entre PC, notebook (simulado no PC) e celular | Todas as trocas passaram, pedidas no celular e no notebook |
| Mudar uma página em um computador, com os três ligados | Chegou ao outro em cerca de 2 segundos; apagada, foi para a lixeira e não voltou |
| Envio de arquivo por Bluetooth (OBEX), contra um receptor simulado | Arquivo idêntico; recusa da pessoa e modelo que não aceita aplicativo são avisados |
| Atualização de um aplicativo para outro, com conexão simulada no A32 | Arquivo idêntico; versão igual, recusa da pessoa e arquivo falso não são instalados |
| Atualização pelo Wi-Fi, pelo botão e pedida em conversa por escrito, com o aplicativo e o Cérebro no mesmo A32 | Achou a versão, resumiu o que muda, perguntou, recebeu o arquivo e chegou à permissão do Android. A confirmação final e o pedido falado ainda não foram testados |
| Atualização do aplicativo, no A32, com conexão local no lugar do Bluetooth | Recusou uma cópia que não era mais nova e levou a nova até a confirmação do Android |

## Limites conhecidos

- O envio por Bluetooth ainda não foi feito entre dois celulares reais. Alguns modelos recusam aplicativos por Bluetooth.
- A Winee do notebook ainda não foi instalada em um notebook real.
- "Para!" funciona melhor que "parar" e às vezes precisa ser repetido.
- "Para!" por cima da voz dela continua sendo o ponto fraco: com um só microfone ao lado do alto-falante, a voz dela cobre a da pessoa. O botão Parar é o caminho garantido.
- O reconhecimento de voz e a nova regra do "Winee On" no PC ainda não foram usados no dia a dia.
- O "para" do PC passou em testes com som simulado; ainda falta o uso real.
- Com caixa de som alta no PC, ela pode se interromper sozinha de vez em quando. Com fone, o eco quase não existe.
- Sem internet, a conversa não funciona. Só os comandos locais respondem.
- Com Wi-Fi ruim, a resposta demora ou se perde.
- Uma noite inteira ligada ainda não foi testada.
- Qualquer pessoa perto do microfone ligado pode dar ordens.
