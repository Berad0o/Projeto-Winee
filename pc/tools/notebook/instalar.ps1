# Instala ou atualiza a Winee neste notebook. Abra pelo INSTALAR.cmd.
# Fica em <sua pasta de usuário>\Winee: Programa e, ao lado, Minhas Memórias.
param([string]$Destino = (Join-Path $env:USERPROFILE 'Winee'), [switch]$SoCopiar)
$ErrorActionPreference = 'Stop'
$aqui = $PSScriptRoot
$app = Join-Path $Destino 'Programa'
$cofre = Join-Path $Destino 'Minhas Memórias'
$primeira = -not (Test-Path -LiteralPath (Join-Path $app 'config\api_keys.json'))

function Say($t) { Write-Host "`n> $t" -ForegroundColor Cyan }
function Find-Python {
    foreach ($c in @((Join-Path $env:LOCALAPPDATA 'Programs\Python\Python315\python.exe'), (Join-Path $env:ProgramFiles 'Python315\python.exe'))) {
        if (Test-Path -LiteralPath $c) { return $c }
    }
    return $null
}
function Install-App($id, $nome) {
    if (-not (Get-Command winget -ErrorAction SilentlyContinue)) { Write-Host "O Windows daqui não tem o winget. Instale $nome pelo site oficial."; return }
    winget install --id $id -e --scope user --accept-source-agreements --accept-package-agreements
}

if (-not [Environment]::Is64BitOperatingSystem) { throw 'A Winee precisa do Windows de 64 bits.' }
$aberta = Get-CimInstance Win32_Process -Filter "Name='pythonw.exe' OR Name='python.exe'" | Where-Object { $_.CommandLine -like "*$app\main.py*" }
if ($aberta) { throw 'A Winee está aberta neste notebook. Feche e abra este instalador de novo.' }

Say $(if ($primeira) { 'Copiando a Winee' } else { 'Atualizando a Winee, sem mexer nas suas configurações' })
# Sem /MIR: numa atualização, nada do que é deste notebook é apagado.
robocopy (Join-Path $aqui 'Programa') $app /E /NJH /NJS /NDL /NFL /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw 'Falha ao copiar o programa' }
if ($primeira) {
    if (Test-Path -LiteralPath $cofre) { throw "Já existe $cofre. Mude essa pasta de lugar antes, para nada ser misturado." }
    robocopy (Join-Path $aqui 'Minhas Memórias') $cofre /E /NJH /NJS /NDL /NFL /NP | Out-Null
    if ($LASTEXITCODE -ge 8) { throw 'Falha ao copiar Minhas Memórias' }
    foreach ($n in 'long_term.json', 'sync_a32.json') { Copy-Item -LiteralPath (Join-Path $aqui "Primeira vez\$n") (Join-Path $app 'memory') -Force }
    New-Item -ItemType Directory -Force (Join-Path $app 'config') | Out-Null
    # Por último: é o que diz que a primeira vez terminou.
    Copy-Item -LiteralPath (Join-Path $aqui 'Primeira vez\api_keys.json') (Join-Path $app 'config') -Force
}
$global:LASTEXITCODE = 0
if ($SoCopiar) { 'Copiado.'; exit 0 }

$py = Find-Python
if (-not $py) {
    Say 'Falta o Python 3.15, que é grátis.'
    if ((Read-Host 'Instalar agora? (s/n)') -match '^[sS]') { Install-App 'Python.Python.3.15' 'o Python 3.15 (python.org)' }
    $py = Find-Python
    if (-not $py) { throw 'Instale o Python 3.15 e abra este instalador de novo. O que já foi copiado continua valendo.' }
}
Say 'Instalando as bibliotecas. Demora alguns minutos e precisa de internet'
& $py -m pip install --disable-pip-version-check -r (Join-Path $app 'requirements.txt') -c (Join-Path $app 'versoes.txt')
if ($LASTEXITCODE) { throw 'As bibliotecas não foram instaladas. Confira a internet e tente de novo.' }
& $py -m playwright install chromium
if ($LASTEXITCODE) { Write-Host 'O navegador próprio dela não foi baixado; o resto funciona.' -ForegroundColor Yellow }

Say 'Colocando na inicialização do Windows e na área de trabalho'
& $py (Join-Path $app 'core\autostart.py') on
$pyw = Join-Path (Split-Path $py) 'pythonw.exe'
$a = (New-Object -ComObject WScript.Shell).CreateShortcut((Join-Path ([Environment]::GetFolderPath('Desktop')) 'Winee.lnk'))
$a.TargetPath = Join-Path $app 'Winee.exe'
$a.Arguments = "`"$pyw`""
$a.WorkingDirectory = $app
$a.Save()

if ($primeira -and -not (Test-Path -LiteralPath (Join-Path $env:LOCALAPPDATA 'Programs\Obsidian\Obsidian.exe'))) {
    Say 'O Obsidian mostra as suas memórias, mas a Winee funciona sem ele.'
    if ((Read-Host 'Instalar o Obsidian? (s/n)') -match '^[sS]') { Install-App 'Obsidian.Obsidian' 'o Obsidian (obsidian.md)' }
}
Say 'Pronto'
if ($primeira) {
    Write-Host 'Falta ligar ao Cérebro, uma vez só:'
    Write-Host '  1. No A32, toque em Parear.'
    Write-Host '  2. Aqui, na Winee, abra Controles e depois Parear celular, e digite o código.'
    Write-Host "No Obsidian, escolha Abrir pasta como cofre: $cofre"
}
Start-Process -FilePath (Join-Path $app 'Winee.exe') -ArgumentList "`"$pyw`"" -WorkingDirectory $app
