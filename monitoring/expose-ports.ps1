# Восстанавливает доступ с Windows к Prometheus (9090) и Grafana (3001) в Podman.
#
# Зачем: в Podman-машине с user-mode networking порты на Windows открывает gvproxy,
# а Podman иногда не регистрирует в нём пробросы, и localhost:9090 не открывается.
# Кроме того, в nftables внутри VM могут остаться DNAT-правила удалённых контейнеров:
# ядро WSL общее и не перезагружается при остановке машины.
#
# Запуск (после podman machine start / podman start prometheus grafana / пересоздания контейнеров):
#   powershell -ExecutionPolicy Bypass -File monitoring\expose-ports.ps1

param(
    [int[]]$Ports = @(9090, 3001)
)

$portList = $Ports -join ' '

# Скрипт выполняется внутри Podman-машины. Передаём его через base64,
# потому что PowerShell 5.1 теряет кавычки при передаче аргументов в podman machine ssh.
$sh = @"
set -u
# 1. Пересобрать правила netavark для запущенных контейнеров,
#    затем удалить DNAT-правила, которые ведут на IP несуществующих контейнеров.
podman network reload --all >/dev/null
ips=`$(podman ps -q | xargs -r podman inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' | tr '\n' ' ')
echo "running container IPs: `$ips"
nft -a list table inet netavark 2>/dev/null | awk '
  /^[[:space:]]*chain / { chain = `$2 }
  /dnat ip to/ {
    for (i = 1; i <= NF; i++) if (`$i == "to") { split(`$(i + 1), a, ":"); ip = a[1] }
    print chain, ip, `$NF
  }' | while read -r chain ip handle; do
  case " `$ips " in
    *" `$ip "*) ;;
    *) nft delete rule inet netavark "`$chain" handle "`$handle" && echo "removed stale rule -> `$ip (chain `$chain)" ;;
  esac
done

# 2. Зарегистрировать проброс портов в gvproxy: Windows 127.0.0.1:PORT -> VM 192.168.127.2:PORT.
for p in $portList; do
  curl -s -m 3 -X POST http://192.168.127.1/services/forwarder/unexpose \
    -d "{\"local\":\"127.0.0.1:`$p\",\"protocol\":\"tcp\"}" >/dev/null
  curl -s -m 3 -X POST http://192.168.127.1/services/forwarder/expose \
    -d "{\"local\":\"127.0.0.1:`$p\",\"remote\":\"192.168.127.2:`$p\",\"protocol\":\"tcp\"}"
  echo "exposed `$p"
done
"@

$b64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($sh.Replace("`r", "")))
podman machine ssh "echo $b64 | base64 -d | bash"

foreach ($p in $Ports) {
    $code = curl.exe -s -m 3 -o NUL -w "%{http_code}" "http://localhost:$p/"
    Write-Host "localhost:$p -> HTTP $code"
}
