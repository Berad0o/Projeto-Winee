# Histórico

PC e celular têm números de versão próprios.

## Cérebro 0.7.2 (30/12/2026)
- Corrigido: com a internet compartilhada por Bluetooth, o endereço mostrado em Perfis e usado no código de parear era o do Bluetooth. Agora o do Wi-Fi vem primeiro.

## Cérebro 0.7.1 e aplicativo 0.7.1 (30/12/2026)
- O limite de 70% das outras pessoas foi retirado por enquanto: ela conversa até o Gemini recusar, e o Cérebro anota quanto tinha sido usado, para conhecer o limite real.
- Corrigido no aplicativo: o texto digitado se perdia na senha do perfil, ao abrir o teclado, e quando chegava uma resposta.

## Cérebro 0.7.0 e aplicativo 0.7.0 (30/12/2026)
- Atualização pelo Wi-Fi: a pessoa pergunta se há versão nova, a Winee confere no Cérebro, diz a versão e o que muda, e só atualiza depois do sim. Também por botão. O arquivo vem pela ligação cifrada e só é aceito com a mesma assinatura e uma versão mais nova.
- Notas da atualização: na primeira abertura da versão nova, a tela conta o que mudou.
- As permissões de microfone, notificações e Bluetooth são pedidas juntas, antes de criar o perfil, com a explicação de cada uma.

## Cérebro 0.6.2 e aplicativo 0.6.0 (30/12/2026)
- Quem já tem a Winee no celular pode passá-la por Bluetooth a outro Android: o aplicativo inteiro ou só a atualização, pelo botão "Passar ou receber a Winee" (hoje "Atualizar ou passar a Winee") ou por voz. A outra pessoa sempre confirma, e uma atualização só é aceita com a mesma assinatura e uma versão mais nova.
- No Cérebro, o mesmo envio ganhou um botão, em Perfis.
- Memória base mais completa: comandos, exemplos do que pedir, botões, privacidade e o que fazer quando algo não funciona.

## Cérebro 0.6.0 e PC 0.1.14 (30/12/2026)
- "Winee On" e "Winee Off" passam por uma segunda conferência no próprio aparelho: o mesmo trecho é ouvido de novo com vocabulário livre, e só vale se ainda soar como o comando. Palavras parecidas ditas em uma conversa deixam de ligar o microfone.
- "Para": no celular, quando alguém fala por cima dela, ela faz uma pausa curta para ouvir e continua de onde estava se não era com ela. "Winee, para" também é reconhecido.
- Quando a voz sai em outro aparelho, o "para" usa o som direto do microfone, sem filtro de eco.
- Reconhecimento de voz: depois de ouvir cinco frases de uma pessoa, a Winee diz quem falou. O modelo roda no celular, e as vozes ficam só nele. Serve para personalizar, não como segurança.

## Cérebro 0.5.0 e aplicativo 0.5.0 (29/12/2026)
- No aplicativo das outras pessoas: notas, alarmes, timers e lembretes por voz ou por escrito. Eles ficam no celular da pessoa e tocam com o aplicativo fechado e longe do Cérebro. Um botão mostra e apaga o que está marcado.
- "Winee Ative" e "Winee Desative" ligam e desligam o microfone do aplicativo, enquanto ele está aberto. São diferentes de "Winee On" e "Winee Off" para um aparelho não mexer no outro. Com o microfone desligado, o som das frases vai só até o Cérebro, na mesma rede, que procura o comando sem mandar nada à internet.
- Memória base: uma página pública com o nome, o significado e o que ela faz, que a Winee de qualquer perfil consulta junto com as memórias da pessoa.
- Com o teclado aberto, o aplicativo não esconde mais o campo e o botão da senha.

## PC 0.1.13 e Cérebro 0.4.3 (28/12/2026)
- Com o microfone desligado, ela não fala por conta própria: nada de puxar conversa, saudação, notícias, alertas do sistema ou aviso de computador desconectado. Lembretes marcados pelo usuário continuam.
- Ela não liga nem troca o microfone em uma fala que o usuário não pediu.
- Ao ligar o microfone, o tempo de silêncio recomeça do zero.

## Cérebro 0.4.2 (28/12/2026)
- Até o perfil estar pronto, ela não atende outro assunto: diz que falta terminar o perfil e repete a pergunta pendente. Só responde a dúvidas sobre o próprio perfil e ao pedido de desinstalar.

## Cérebro 0.4.1 e aplicativo 0.4.0 (28/12/2026)
- Na primeira abertura, o aplicativo pergunta se a pessoa quer prosseguir. Com "Não", ele fecha e abre a remoção do Android; antes do "Sim", não pede permissão nem se conecta.
- Ela pergunta se é para criar um perfil novo ou entrar em um que já existe. Ao criar: nome do perfil, como a pessoa quer ser chamada e senha.
- Botão Sair, com confirmação. Para voltar, no mesmo celular ou em outro, é preciso a senha.

## PC 0.1.12, Cérebro 0.4.0 e aplicativo 0.3.0 (28/12/2026)
- Winee para o notebook: o mesmo programa do PC, com identidade própria. Um script monta a pasta e outro instala ou atualiza, sem mexer nas configurações de lá.
- Três aparelhos na mesma conta: por voz, em qualquer um, escolhe-se quem ouve e quem fala. Quando dois computadores ouvem a mesma frase, só um responde.
- Minhas Memórias iguais nos três, passando pelo celular. Uma página apagada em um computador vai para a lixeira do outro; muitas de uma vez são tratadas como acidente e voltam.
- O Cérebro passa o aplicativo por Bluetooth para o Android de outra pessoa e, depois, as versões novas. A pessoa sempre confirma, e o aplicativo só aceita uma versão mais nova assinada com a mesma chave.
- No aplicativo, "desinstalar" por voz ou por escrito abre a desinstalação do Android.
- Ainda não testado: a instalação em um notebook real e o envio por Bluetooth entre dois celulares reais.

## PC 0.1.11, Cérebro 0.3.0 e aplicativo 0.2.0 (28/12/2026)
- Uso do dia em porcentagem, em um botão pequeno, no celular e no PC. É uma estimativa: a API informa quanto cada resposta gastou, mas não quanto resta.
- As outras pessoas dividem até 70% desse uso; o administrador não tem limite.
- Modo Noturno com horário automático, por voz ou no relógio da tela. Os modos valem também para cada perfil nos outros celulares.
- Tela avermelhada no Modo Fúria e quase preta no Modo Noturno, no celular e no PC.
- Ela sabe a própria versão, o que cada modo faz, os horários programados e o que está funcionando.
- "Minhas Memórias" em cartões, com busca e páginas formatadas.
- "Para" é ouvido em todos os aparelhos, mesmo com o microfone desligado, e a voz dela é retirada do som também no PC. Ainda falha: em som gravado no A32, reconheceu menos da metade dos "para" ditos por cima da voz dela, e nenhum no último teste em voz alta. O botão Parar continua valendo.

## PC 0.1.10, Cérebro 0.2.0 e aplicativo 0.1.0 (28/12/2026)
- Novo aplicativo para os celulares de outras pessoas. Ele se apresenta, cria o perfil por voz ou por escrito e pede uma senha.
- Cada perfil tem as próprias memórias e listas. O administrador vê os perfis no Cérebro, troca senhas e apaga.
- O aplicativo é só microfone, alto-falante e tela: a chave da API e as memórias ficam no Cérebro. Ligação com chaves ECDH e AES-256-GCM; o celular reconhece a central e avisa se ela mudar.
- Testado com três perfis simulados: tentativas de ler outro perfil, controlar o PC, obter a chave ou usar comandos internos não deram em nada. Falta testar em um segundo celular real e com voz pelo microfone dele.
- Limite atual: só funciona na mesma rede do Cérebro.

## PC 0.1.9 e celular 0.1.10 (28/12/2026)
- As notas do Obsidian, agora "Minhas Memórias", fazem parte do que ela sabe: responde com elas sem precisar abrir nada nem ouvir o pedido. O que não couber, ela procura.
- Cada aparelho tem nome: o PC diz qual Winee iniciou, e o celular avisa qual aparelho desconectou.
- "Winee" aparece nos aplicativos de inicialização do Windows, com nome e ícone próprios. A chave do Windows e o botão do programa são a mesma coisa.

## PC 0.1.8 e celular 0.1.9 (28/12/2026)
- Com uma versão antiga ainda aberta no PC, o celular avisa que é preciso reabri-la, em vez de repetir o PIN.
- Um pedido repetido na mesma conversa volta a valer, e o número falado nunca aparece no registro do celular.

## PC 0.1.7 e celular 0.1.8 (28/12/2026)
- Resumo do dia: tempo, compromissos, lembretes e estado do PC em uma resposta. O tempo vem do [Open-Meteo](https://open-meteo.com/) (CC BY 4.0), direto pelo celular.
- Agenda do Google só para leitura, pela agenda do próprio Android.
- Listas e notas por voz, guardadas em uma página do Obsidian.
- Modo Noturno: só responde quando chamada pelo nome e não fala nada por conta própria; alarmes, lembretes e pedidos continuam.
- Modo Fúria: ela responde com raiva, só de brincadeira.
- Os modos ficam no celular, em dois botões ou por voz, e o PC acompanha.

## PC 0.1.6 e celular 0.1.7 (27/12/2026)
- Lembretes, alarmes e timers no celular, com repetição. Tocam na hora sem o PC e sem internet; o que é pedido ao PC também fica no celular.
- PIN falado para desligar ou reiniciar o PC, mexer no Wi-Fi e fechar vários programas. Quem confere é o programa, não o modelo de voz; só um resumo embaralhado (PBKDF2) é guardado, e três erros cancelam o pedido.

## Celular 0.1.6 (27/12/2026)
- A tela de descanso também acorda quando a resposta do PC sai pelo celular.
- O painel e o descanso dizem quando o microfone do próprio celular está desligado.

## PC 0.1.5 e celular 0.1.5 (27/12/2026)
- Temperatura da placa de vídeo no painel e nas respostas.
- A Winee diz quais microfones estão ligados e por onde sai a resposta, consultando os dois aparelhos na hora.
- A tela de descanso dá lugar à tela normal quando ela responde ou recebe um comando.
- Avisos falados de CPU, memória e placa de vídeo desligados: ela só informa quando perguntam.

## PC 0.1.4 (27/12/2026)
- Uso da placa de vídeo também em AMD e Intel, pelos contadores do Windows.
- Com fone no PC, o que se diz ao celular enquanto ela fala pelo PC não é mais descartado.

## Celular 0.1.4 (27/12/2026)
- Vigia que reabre o aplicativo se ele fechar.
- Abre sozinha quando o celular reinicia.
- Tela de descanso com relógio que muda de lugar.

## PC 0.1.3 e celular 0.1.3 (27/12/2026)
- Comando "para" enquanto ela fala.
- Cancelamento de eco próprio no celular.
- Nova tentativa automática quando a internet está lenta.
- Painel web fechado por padrão e só na rede de casa.
- Sites como YouTube Music abrem no navegador quando não há programa instalado.

## Antes disso
- Aplicativo Android, pareamento, ligação cifrada e memórias sincronizadas.
- Escolha, por voz, de qual aparelho ouve e qual responde.
- Ordens do celular para o PC com o microfone do PC desligado.
- "Winee On" e "Winee Off" reconhecidos sem internet.
- Controle do YouTube Music no navegador.
- Leitura das notas do Obsidian e escrita na página do projeto.
- Nome, voz, interface e fala em português do Brasil.

## Mudanças em relação ao MARK LVIII

**Criados para a Winee**
- Todo o conteúdo de `celular/`
- `pc/core/a32_link.py`, `gpu_load.py`, `mic_voice.py`, `stop_word.py`, `vault.py`, `exit_phrase.py`
- `pc/actions/celular.py`, `minhas_memorias.py`, `onde_ouvir.py`, `youtube_music.py`

**Principais arquivos modificados**
- `pc/main.py`, `pc/ui.py`, `pc/gui/`, `pc/dashboard/`, `pc/core/prompt.txt`, `pc/locales/pt.json`
- `pc/actions/open_app.py`, `browser_control.py`, `computer_settings.py`, `window_control.py`, `youtube_video.py`, entre outras
- `pc/providers/`: textos e vozes em português

## Próximos passos
- Notebook como mais um aparelho controlado.
- Outro celular como controle.
- TV e ar-condicionado.
- Confirmação extra, por voz e PIN, para ações sensíveis.
