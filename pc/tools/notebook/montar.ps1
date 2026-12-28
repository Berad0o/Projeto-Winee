# Monta a pasta "Winee Notebook", para copiar ao notebook e instalar lá.
# Uso: .\montar.ps1      Rode de novo depois de cada versão nova: lá, o mesmo instalador só atualiza.
#
# A pasta leva a chave do Gemini, o PIN (cifrado) e as memórias: não vai para o GitHub nem para outras pessoas.
# Não leva o pareamento do PC: o notebook é outro aparelho e pede o próprio código ao Cérebro.
param([string]$Destino)
$ErrorActionPreference = 'Stop'
$app = Split-Path (Split-Path $PSScriptRoot)
$casa = Split-Path $app
if (-not $Destino) { $Destino = Join-Path $casa 'Winee Notebook' }
$cofre = Join-Path $casa 'Minhas Memórias'
if (-not (Test-Path -LiteralPath $cofre)) { throw "Não achei $cofre" }

function Copy-Folder($de, $para, $pastas, $arquivos) {
    robocopy $de $para /MIR /NJH /NJS /NDL /NFL /NP /XD $pastas /XF $arquivos | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "Falha ao copiar $de" }
    $global:LASTEXITCODE = 0
}
New-Item -ItemType Directory -Force $Destino | Out-Null
Copy-Folder $app (Join-Path $Destino 'Programa') @('__pycache__', 'certs', 'logs', 'whatsapp_web', 'cloud_state') `
    @('*.pyc', '*.log', 'Winee.exe', 'api_keys.json', 'routines.json', 'long_term.json', 'sync_a32.json')
Copy-Folder $cofre (Join-Path $Destino 'Minhas Memórias') @('.trash') @('workspace.json')

# O que é da pessoa vai à parte: o instalador só usa na primeira vez, para uma atualização não desfazer nada.
$pessoal = Join-Path $Destino 'Primeira vez'
New-Item -ItemType Directory -Force $pessoal | Out-Null
$utf8 = New-Object Text.UTF8Encoding $false
$cfg = [IO.File]::ReadAllText((Join-Path $app 'config\api_keys.json')) | ConvertFrom-Json
foreach ($n in 'a32_link', 'window_place', 'input_device', 'output_device', 'vault_path') { $cfg.PSObject.Properties.Remove($n) }
$cfg | Add-Member -Force device ([pscustomobject]@{ id = 'notebook'; name = 'Notebook Berad0o' })
[IO.File]::WriteAllText((Join-Path $pessoal 'api_keys.json'), ($cfg | ConvertTo-Json -Depth 20), $utf8)
foreach ($n in 'long_term.json', 'sync_a32.json') { Copy-Item -LiteralPath (Join-Path $app "memory\$n") $pessoal -Force }

# As mesmas versões das bibliotecas daqui, que já foram testadas.
$ErrorActionPreference = 'Continue'
$versoes = python -m pip list --format=freeze 2>$null | Where-Object { $_ -match '^[\w.\-]+==[\w.+!]+$' -and $_ -notmatch '^(pip|setuptools|wheel)==' }
$ErrorActionPreference = 'Stop'
if (-not $versoes) { throw 'O pip não listou as bibliotecas' }
[IO.File]::WriteAllLines((Join-Path $Destino 'Programa\versoes.txt'), [string[]]$versoes, $utf8)

Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'instalar.ps1'), (Join-Path $PSScriptRoot 'INSTALAR.cmd'), (Join-Path $PSScriptRoot 'LEIA-ME.txt') $Destino -Force
$t = (Get-ChildItem -LiteralPath $Destino -Recurse -File -Force | Measure-Object Length -Sum)
"Pronto: $Destino ($($t.Count) arquivos, $([int]($t.Sum / 1MB)) MB)"
