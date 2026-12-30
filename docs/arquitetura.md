# Arquitetura

## Visão geral

O celular é o centro: ele espera conexões na rede de casa (porta TCP 47631), e o computador o procura e se conecta. Cada lado consegue ouvir e falar sozinho. Ligados, eles combinam quem responde.

## O caminho de um pedido

1. **"Winee On"** é reconhecido no próprio aparelho (Vosk). Até aí, nenhum som sai dele.
2. A conversa abre na Gemini Live API, que recebe o áudio e devolve a voz.
3. Quando o pedido é uma ação, o modelo escolhe uma ferramenta.
4. Se a ação é do computador, o celular a envia pela ligação cifrada. O PC executa, confere e devolve o resultado.
5. **"Para!"** interrompe a fala. **"Winee Off"** encerra a conversa.

## Celular (`celular/src/com/winee/brain/`)

| Arquivo | Função |
|---|---|
| `BrainService` | O serviço sempre ligado: junta escuta, conversa, fala e ligação |
| `MainActivity` | A tela: estado, microfone, pareamento e notas |
| `Wake` | Reconhece "Winee On" e "Winee Off" sem internet, em duas etapas: um vocabulário mínimo percebe, um livre confirma |
| `StopWord` | Reconhece "para" enquanto ela fala e faz a pausa curta quando alguém fala por cima |
| `Voices` | Aprende vozes e diz quem falou, sem internet (sherpa-onnx) |
| `Echo` | Tira do microfone a voz da própria Winee |
| `Ears` | Separa frases do ruído e decide se a frase é do celular ou do PC |
| `Live` | A conversa com a Gemini Live API |
| `Link` | A ligação cifrada e o pareamento |
| `Tools` | As ferramentas que o modelo pode usar |
| `Store` | Ajustes, memórias e a cópia das notas |
| `Switch` | Reconhece "Winee Ative" e "Winee Desative" ditos no celular de outra pessoa: o modelo inglês ouve o nome, o português o comando |
| `Pass` | O envio por Bluetooth do aplicativo e das versões novas, igual no Cérebro e no aplicativo |
| `News` | As notas de cada versão do aplicativo, escritas em `aplicativo/res/raw/novidades.txt` |
| `Near` | O que o Cérebro envia: o aplicativo que ele leva dentro |
| `Alive` | O vigia: reabre o aplicativo se ele fechar |
| `BootReceiver` | Abre a Winee quando o celular reinicia |
| `Rest` | A tela de descanso |

## Computador (`pc/`)

| Caminho | Função |
|---|---|
| `main.py` | A sessão de voz e a ligação de todas as partes |
| `ui.py`, `gui/` | A interface (PyQt6) |
| `core/a32_link.py` | O lado do PC na ligação com o celular e a sincronização |
| `core/device.py` | Diz se este é o PC ou o notebook |
| `tools/notebook/` | Monta e instala a Winee do notebook |
| `core/mic_voice.py` | "Winee On" e "Winee Off" |
| `core/stop_word.py` | "Para" |
| `core/vault.py` | Leitura das notas do Obsidian e escrita em uma única página |
| `actions/` | Uma ação por arquivo: programas, navegador, janelas, arquivos, música |
| `providers/` | Outros motores de voz e de texto, opcionais |
| `dashboard/` | O painel web opcional |

`pc/AGENTS.md` traz as regras para quem for mudar o código.

## Segurança

- **Pareamento:** o código vale uma vez, por cinco minutos e até cinco tentativas. Ele gera um segredo de 32 bytes próprio de cada par.
- **Ligação:** cada quadro usa AES-256-GCM, com chave feita desse segredo e de números aleatórios dos dois lados.
- **O que o celular pode pedir ao PC:** só uma lista fixa de ferramentas. Arquivos podem ser vistos, não alterados.
- **Atualização por Bluetooth:** o aplicativo confere o nome, a versão e a assinatura antes de oferecer ao Android, e a pessoa confirma nos dois.
- **Atualização pelo Wi-Fi:** vem do Cérebro já conhecido, pela ligação cifrada, com a mesma conferência de assinatura e versão.
- **Painel web:** fechado por padrão. Abre só a pedido, só na rede de casa e com limite de tentativas.
- **Chaves e memórias:** ficam apenas nos aparelhos, fora deste repositório.
- **Limite conhecido:** a Winee pode dizer quem falou, mas isso não é uma tranca: uma gravação pode enganá-la. Quem estiver perto do microfone ligado ainda pode dar ordens.
