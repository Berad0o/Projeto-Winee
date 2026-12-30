# Winee

**Assistente de voz em português que vive em um celular Android antigo e controla o computador.**

> **In short (EN):** a Brazilian Portuguese voice assistant. An old Galaxy A32 runs as the always-on "brain" (native Android app, plain Java), linked to a Windows PC over an encrypted local connection. Wake and stop words are recognised offline; conversation uses the Gemini Live API. The PC side is a modified version of an open project, credited below.

![Tela da Winee no computador](docs/imagens/pc.png)

## O que ela é

A Winee começou como uma adaptação de um assistente para computador e virou um sistema de vários aparelhos:

- **Celular (o "Cérebro"):** um Galaxy A32 que estava parado. Fica ligado o tempo todo, ouve, conversa e guarda as memórias.
- **Computador (PC e notebook):** executa os pedidos, como abrir programas, controlar o navegador e o YouTube Music.

O celular continua funcionando com o computador desligado.

## O que ela faz

| Recurso | Como funciona |
|---|---|
| **"Winee On" / "Winee Off"** | Liga e desliga o microfone por voz. Com ele desligado, a escuta é feita no próprio aparelho e nada é enviado à internet |
| **"Para!"** | Interrompe a resposta no meio, sem confundir com o "para" que ela mesma diz (em melhoria: por cima da voz dela, ainda falha com frequência) |
| **Reconhecer quem fala** | Aprende uma voz com cinco frases e diz quem falou. Tudo no celular, sem internet; não serve como senha |
| **Controle do PC pelo celular** | Abre programas, sites e abas, mexe em janelas e volume, mesmo com o microfone do PC desligado |
| **YouTube Music** | Usa os botões da página já aberta no navegador e confere se a ação aconteceu |
| **Escolha de quem ouve e quem fala** | PC, notebook, celular ou todos, por voz, sem duas respostas ao mesmo tempo |
| **Sabe do próprio estado** | Diz quais microfones estão ligados, por onde responde e como está o PC, incluindo uso e temperatura da placa de vídeo |
| **Lembretes e timers** | Tocam no celular na hora marcada, com o PC desligado e até sem internet |
| **Resumo do dia** | Tempo, agenda do Google, lembretes e estado do PC em uma resposta |
| **Listas por voz** | "Anota leite na lista de compras" vai para uma página do Obsidian |
| **Modo Noturno e Modo Fúria** | No primeiro, só responde se chamada pelo nome. Pode ligar sozinho no horário escolhido, e a tela fica quase preta. O segundo é brincadeira: ela responde furiosa e a tela fica vermelha |
| **Uso do dia** | Mostra em porcentagem, por estimativa, quanto da API já foi usado. As outras pessoas dividem até 70%; o administrador não tem limite |
| **PIN falado** | Pedido antes de desligar o PC e de outras ações perigosas. Quem confere é o programa, não o modelo de voz |
| **Memória no Obsidian** | Responde usando as notas sem ninguém pedir, e anota em páginas próprias. PC, notebook e celular se sincronizam |
| **Perfis** | Outras pessoas usam a Winee no próprio Android, com nome, senha e memórias separadas. Tem notas, alarmes, timers e o comando "Winee Ative" / "Winee Desative". O aplicativo tem 93 KB e nenhum segredo: a conversa é aberta pelo Cérebro |
| **Instalar e atualizar** | O Cérebro, ou qualquer celular que já tenha o aplicativo, passa a Winee por Bluetooth para outro Android (falta testar entre dois celulares reais). No Wi-Fi, a Winee confere se há versão nova, pergunta, atualiza e mostra o que mudou |
| **Sempre ligada** | Reabre sozinha depois de travar ou de o celular reiniciar, com tela de descanso |

<p>
  <img src="docs/imagens/celular.png" alt="Aplicativo no celular" width="260">
  <img src="docs/imagens/celular-descanso.png" alt="Tela de descanso no celular" width="260">
</p>

## Como as partes se ligam

```mermaid
flowchart LR
    V([Voz]) --> C
    subgraph C[Celular: Cérebro]
        L[Escuta local<br>Vosk] --> G[Conversa]
        G --- M[(Memórias e notas)]
    end
    subgraph P[Computador]
        F[Ações: programas,<br>navegador, música]
        N[(Obsidian)]
    end
    C <-->|Rede de casa<br>AES-256-GCM| P
    G <-->|Internet| API[Gemini Live API]
```

Detalhes em [docs/arquitetura.md](docs/arquitetura.md).

## Desafios técnicos

- **Interromper a própria fala.** O microfone também ouve a Winee, e "para" é uma palavra muito comum. Um filtro adaptativo tira a voz dela do microfone, um reconhecedor acompanha o som que está saindo, e o comando só vale se não foi ela quem disse.
- **Cancelamento de eco próprio.** O do Android só funciona em modo de chamada e, no A32, silenciava o microfone. O aplicativo tem o seu, com filtro adaptativo no domínio da frequência.
- **Sincronização sem "dono".** As memórias mudam dos dois lados. A junção compara com a última versão em comum e guarda uma cópia quando há conflito.
- **Vários usuários sem misturar ninguém.** Quem decide o perfil é o Cérebro, não o modelo de voz: cada ferramenta só alcança o perfil que entrou com senha, mesmo se alguém pedir o contrário. Senhas viram hash com sal, e cinco erros seguidos bloqueiam por um tempo.
- **Ligação segura.** Código de pareamento de uso único e quadros cifrados com AES-256-GCM. Aparelhos não pareados são recusados.

## Testes

Os principais resultados, medidos no A32 real e no PC, com os limites conhecidos, estão em [docs/testes.md](docs/testes.md).

## Tecnologias

Python 3, PyQt6, Java (Android SDK, sem Android Studio), Gemini Live API, Vosk, sherpa-onnx, WebSocket, sockets TCP, AES-GCM, UI Automation do Windows, PowerShell e ADB.

## Organização

```
pc/            programa do computador (Python)
celular/       aplicativo do Cérebro (Java)
aplicativo/    aplicativo para os outros celulares (Java)
docs/          arquitetura, instalação, testes e histórico
ferramentas/   script que atualiza este repositório sem levar dados pessoais
```

- [Como instalar](docs/instalacao.md)
- [Arquitetura e mapa dos arquivos](docs/arquitetura.md)
- [Testes e limites](docs/testes.md)
- [Histórico de versões](docs/historico.md)

## Autoria e créditos

**A parte do computador é uma versão modificada do [MARK LVIII, de FatihMakes](https://github.com/FatihMakes/Mark-LVIII)**, sob licença [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/). A base do programa, a interface e a maior parte das ações são do projeto original, cujo texto está em [pc/README-original.md](pc/README-original.md).

**O que é da Winee:** o aplicativo Android, a ligação entre os aparelhos, os comandos de voz locais, o controle do YouTube Music, a integração com o Obsidian e a adaptação para o português. A lista está em [docs/historico.md](docs/historico.md).

Projeto de **Berado**: ideia, requisitos, decisões e testes de uso. O código foi escrito com assistência de IA (Claude Code).

## Licença

[CC BY-NC 4.0](LICENSE), a mesma do projeto original: uso livre **sem fins comerciais**, com crédito. Modelos e bibliotecas de terceiros mantêm as próprias licenças.
