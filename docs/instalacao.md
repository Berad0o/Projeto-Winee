# Como instalar

> Este guia descreve como o projeto está montado no meu computador (Windows 11 e Galaxy A32 com Android 13). Ele ainda não foi repetido do zero em outra máquina.

Você vai precisar de uma chave da [Gemini API](https://aistudio.google.com/apikey). Ela é digitada na primeira abertura e nunca deve ir para o repositório.

## Computador

Com Python 3.11 ou mais novo, na pasta `pc/`:

```powershell
python setup.py
```

Para os comandos de voz sem internet, instale o Vosk em uma pasta separada:

```powershell
python -m pip install vosk==0.3.45 srt tqdm --no-deps --target voz_local\lib
```

Depois baixe estes dois modelos e extraia cada um dentro de `pc\voz_local\modelo\`:

- [vosk-model-small-en-us-0.15](https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip) para "Winee On" e "Winee Off"
- [vosk-model-small-pt-0.3](https://alphacephei.com/vosk/models/vosk-model-small-pt-0.3.zip) para "para"

E abra o programa:

```powershell
python main.py
```

As notas são procuradas em uma pasta do Obsidian chamada `Minhas Memórias`, ao lado da pasta do programa. Sem ela, o resto funciona normalmente.

## Celular

O aplicativo é montado por script, sem Android Studio. O `construir.ps1` espera o JDK 17 ou mais novo no sistema e uma pasta `Ferramentas Android` ao lado de `celular/`, com:

| Caminho em `Ferramentas Android` | O que é |
|---|---|
| `sdk\build-tools\android-15` | Android SDK Build Tools |
| `sdk\platform-35\android-35` | Plataforma Android 35 |
| `sdk\platform-tools\platform-tools` | ADB |
| `libs\Java-WebSocket-1.6.1.jar`, `libs\slf4j-api-2.0.20.jar` | WebSocket e registro |
| `libs\vosk`, `libs\jna` | Os pacotes AAR do Vosk e do JNA, extraídos |
| `libs\sherpa\jni\arm64-v8a\libsherpa-onnx-jni.so` | Do pacote AAR do [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/releases) |
| `libs\sherpa\voz.onnx` | O `wespeaker_en_voxceleb_resnet34_LM.onnx`, dos [modelos de reconhecimento de voz](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models), renomeado |

Com o celular no cabo e a depuração USB ligada, na pasta `celular/`:

```powershell
.\construir.ps1 -Instalar
```

A primeira montagem cria o `winee.keystore`. Guarde esse arquivo: sem ele não dá para atualizar o aplicativo por cima.

No celular, permita o microfone, o uso sem restrição de bateria e "Aparecer sobre outros apps", que é o que deixa a Winee voltar sozinha.

O `construir.ps1` da pasta `aplicativo/` monta o programa para os celulares de outras pessoas. Rode-o antes do da pasta `celular/`: assim o Cérebro leva esse aplicativo junto e pode passá-lo por Bluetooth.

## Notebook

Em `pc\tools\notebook`, o `montar.ps1` cria uma pasta para copiar ao notebook, e o `INSTALAR.cmd` de dentro dela instala ou atualiza. A pasta leva a chave da API e as notas: não publique nem empreste.

## Ligar os aparelhos

1. No celular, toque em **Parear**.
2. No PC ou no notebook, abra **Controles**, depois **Parear celular**, e digite o código.
