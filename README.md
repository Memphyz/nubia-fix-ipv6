# nubia-fix-ipv6

Serviço Android que bloqueia o IPv6 **só no Wi-Fi**, sem root. Serve para celulares em que o IPv6 do Wi-Fi para de responder e leva junto a resolução de nomes: a internet parece cair e só volta religando o Wi-Fi.

Requer Android 14 ou mais novo e não depende de nada do fabricante. Nasceu de um Nubia NX779J (RedMagic OS 11, Android 16), o único em que foi testado até agora.

> **Estado:** em testes. Com DNS particular em modo hostname, o bloqueio vale para os apps, mas **não** para as consultas de DNS do sistema.

## O problema

Com o defeito ativo, o IPv4 funciona e o IPv6 não. O resolvedor de DNS do Android, com DNS particular em modo hostname, tenta primeiro os servidores IPv6 e espera até 30 segundos por um que não responde. Para quem usa, parece que a internet caiu.

## Como funciona

- Um `VpnService` abre um túnel local com um endereço IPv4 e nenhuma rota. O Android cria uma rota "inalcançável" para todo o IPv6, e o IPv4 segue direto pelo Wi-Fi. O app não lê pacotes.
- Com DNS particular em "Automático" ou desligado, o túnel anuncia os servidores DNS **IPv4 que o próprio Wi-Fi já informou**. Sem isso, o resolvedor do sistema ignora a VPN e continua tentando o IPv6.
- Com DNS particular em modo hostname, o túnel não anuncia DNS: o Android descartaria os servidores e nenhum nome resolveria. O app nunca altera esse ajuste.
- Fora do Wi-Fi, o túnel é fechado e o IPv6 volta ao normal.
- Sem anúncios, sem coleta, sem servidor. O app nem pede permissão de internet.

## Instalar

Requer Android 14 ou mais novo.

1. Baixe o APK em **Releases** e instale.
2. O app não tem ícone na tela inicial. Abra a tela dele de um destes jeitos:
   - edite os botões das Configurações rápidas, adicione **Bloqueio IPv6** e toque nele;
   - ou vá em Configurações > Apps > Bloqueio IPv6 > Configurações adicionais no app.
3. Toque em **Dar permissão e ligar** e aceite o pedido de VPN.
4. Em Configurações > VPN, na engrenagem de **Bloqueio IPv6**, ligue **VPN sempre ativa**. Deixe **Bloquear conexões sem VPN** desligado.
5. Em Configurações > Rede > DNS particular, prefira **Automático**. Com nome de host, as consultas de DNS ficam fora do bloqueio.
6. Tire o app da otimização de bateria e, se o aparelho tiver essa opção, permita o início automático.

## Limitações

- O Android só permite uma VPN por vez. Com outra VPN ligada, o bloqueio para.
- O ícone de VPN aparece enquanto o bloqueio está ativo.
- Com "VPN sempre ativa", o Android pode avisar que a VPN está desconectada nos dados móveis. É esperado, porque o túnel é fechado de propósito.
- Só ajuda se o defeito for no IPv6 do Wi-Fi. Em um Wi-Fi sem IPv4, o bloqueio fica em pausa.
- Depois de "Forçar parada", é preciso abrir a tela do app de novo.
- Em um Wi-Fi que não informa DNS IPv4, os nomes ainda podem falhar durante o defeito.

## Desinstalar

Desligue **VPN sempre ativa** e desinstale em Configurações > Apps > Bloqueio IPv6. Nenhum ajuste do sistema fica alterado.

## Compilar

Precisa do JDK 21 e do Android SDK 36.

```
gradlew.bat :app:assembleRelease
```

A chave de assinatura fica fora do repositório, em `%USERPROFILE%\.android-keys\nubia-fix-ipv6`: `release.jks` e `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`). Sem ela, o APK sai sem assinatura. Guarde uma cópia: sem a mesma chave, uma versão nova não instala por cima da antiga.
