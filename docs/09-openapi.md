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
