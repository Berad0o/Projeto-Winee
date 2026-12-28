# Copia o código das pastas de trabalho para este repositório, sem chaves nem dados pessoais.
# Uso: .\ferramentas\atualizar.ps1      Não envia nada: só copia e confere.
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot
$claude = Split-Path $repo
$pc = Join-Path $claude 'Mark-LVIII-main'
$cel = Join-Path $claude 'Winee Android'

function Copy-Clean($from, $to) {
    # /MIR deixa o destino igual à origem; só mexe dentro do repositório.
    robocopy $from $to /MIR /NJH /NJS /NDL /NFL /NP /XD __pycache__ certs whatsapp_web logs `
        /XF *.pyc *.log *.db *.keystore api_keys.json long_term.json sync_a32.json routines.json `
        weather_cache.json token*.json client_secret*.json *credentials*.json | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "Falha ao copiar $from" }
}

foreach ($d in 'actions', 'agents', 'config', 'core', 'dashboard', 'gui', 'locales', 'memory', 'models', 'plugins', 'providers', 'tools') {
    Copy-Clean (Join-Path $pc $d) (Join-Path $repo "pc\$d")
}
foreach ($f in 'main.py', 'ui.py', 'setup.py', 'requirements.txt', 'AGENTS.md', 'LICENSE') { Copy-Item (Join-Path $pc $f) (Join-Path $repo 'pc') -Force }
Copy-Item (Join-Path $pc 'readme.md') (Join-Path $repo 'pc\README-original.md') -Force

foreach ($d in 'src', 'res') { Copy-Clean (Join-Path $cel $d) (Join-Path $repo "celular\$d") }
foreach ($f in 'AndroidManifest.xml', 'construir.ps1') { Copy-Item (Join-Path $cel $f) (Join-Path $repo 'celular') -Force }

$app = Join-Path $claude 'Winee Celular'
foreach ($d in 'src', 'res') { Copy-Clean (Join-Path $app $d) (Join-Path $repo "aplicativo\$d") }
foreach ($f in 'AndroidManifest.xml', 'construir.ps1') { Copy-Item (Join-Path $app $f) (Join-Path $repo 'aplicativo') -Force }

# Conferência: nada com cara de segredo pode ficar aqui.
$pattern = 'AIza[0-9A-Za-z_-]{30,}|sk-[A-Za-z0-9]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|-----BEGIN [A-Z ]*PRIVATE KEY-----|[A-Za-z0-9._%+-]+@(gmail|hotmail|outlook)\.com|192\.168\.(10|100)\.\d+'
$allowed = 'user@gmail\.com|you@gmail\.com|example|name@gmail\.com'
$bad = Get-ChildItem $repo -Recurse -File -Force | Where-Object { $_.FullName -notmatch '\\\.git\\' -and $_.Length -lt 5MB -and $_.Name -ne 'atualizar.ps1' -and $_.Name -notmatch '^LICENSE' } |
    Select-String -Pattern $pattern | Where-Object { $_.Line -notmatch $allowed }
$names = Get-ChildItem $repo -Recurse -File -Force | Where-Object { $_.Name -match '^(api_keys|long_term|sync_a32|routines)\.json$|\.(keystore|db|pem|key)$' }
if ($bad -or $names) {
    $bad | ForEach-Object { "SUSPEITO: $($_.Path):$($_.LineNumber)" }
    $names | ForEach-Object { "ARQUIVO PROIBIDO: $($_.FullName)" }
    throw 'Não envie: confira os itens acima.'
}
$n = Get-ChildItem $repo -Recurse -File -Force | Where-Object { $_.FullName -notmatch '\\\.git\\' }
"Repositório atualizado: $($n.Count) arquivos, $([math]::Round(($n | Measure-Object Length -Sum).Sum / 1MB, 1)) MB, nenhum segredo encontrado."
exit 0
