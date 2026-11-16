# 09 — kontrakt OpenAPI

Uruchom usługi jak w etapie 07. Surowy kontrakt: GET /openapi z nagłówkiem
Accept: application/json, na portach 8080 i 8081. Swagger UI w trybie dev:
/q/swagger-ui. Kontrakt zawiera nazwę, wersję, opisy operacji i tagi kontekstów.

Order ma osobne DTO odpowiedzi; kwoty i rabat są string, identyfikatory są
integer/int64. Nie zależymy od automatycznej interpretacji getterów encji JPA
przez generator. Kontrakt opisuje 400 i 404 wraz ze schematem błędu JSON.

OpenApiContractTest pobiera rzeczywisty kontrakt i waliduje odpowiedź 200,
400 dla niewłaściwego rabatu i 404 dla brakującego zamówienia za pomocą JSON
Schema Validator. Zapisuje `target/openapi-contract/order-before.json` oraz
kopię `order-breaking.json`, w której customerId zmienia typ integer → string.
Istniejąca odpowiedź przechodzi bazowy kontrakt i nie przechodzi zmienionego.
To zmiana niekompatybilna dla klienta oczekującego liczby; wymaga nowej wersji
lub okresu migracji, a nie jedynie aktualizacji dokumentacji.

Build zapisuje także kontrakty obu serwisów w target/openapi. Weryfikacja:
`bash scripts/verify.sh`; commit z bramką: `bash scripts/commit-stage.sh`.

## Podman na macOS

Ten etap został sprawdzony z Podmanem. Wymuś natywny provider, ponieważ samo
`podman compose` może wybrać zainstalowany `docker-compose`:

```bash
export PODMAN_COMPOSE_PROVIDER=/opt/homebrew/bin/podman-compose
```

Projekt wymaga JDK 25. Polecenie `java -version` powinno wskazywać wersję 25,
a usługa API Podmana w VM powinna działać z `podman system service --time=0`,
żeby Testcontainers nie tracił bezczynnych połączeń.

**Najkrótsza kontrola etapu:** Uruchom usługi jak w etapie 07 i sprawdź `GET /openapi` w obu usługach.


RabbitMQ działa pod rootless Podmanem jako użytkownik obrazu `999:999`. Wpis
`user: "999:999"` w `compose.yaml` zapobiega błędowi odczytu
`/var/lib/rabbitmq/.erlang.cookie`.
