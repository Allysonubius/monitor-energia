# ⚡ Monitor de Energia

App Android que avisa quando **a energia de casa cai**, detectando a queda do Wi-Fi do roteador.
Com o alarme ativado, se a rede de casa sumir, o celular **toca um alarme por 5 minutos** (ou até você desativar),
mesmo com o app fechado e a tela bloqueada.

## Download

**[⬇ Baixar a versão mais recente (APK)](https://github.com/Allysonubius/monitor-energia/releases/latest)**

Depois de instalado, o próprio app avisa e instala as próximas versões (aba **Ajustes → Atualizações**).

## Funcionalidades

- **Várias redes Wi-Fi**: conecte-se a cada Wi-Fi da casa (roteador, repetidor, 2.4/5 GHz) e toque em **Validar**.
  Só é possível validar a rede à qual o celular está conectado no momento.
- **Ativar/desativar**: ative quando estiver em casa; desative antes de sair.
- **Duas formas de detecção**
  - *Conexão*: o celular perdeu a rede monitorada e não voltou dentro do tempo de confirmação (10 s a 2 min).
  - *Sinal* (opcional): uma rede monitorada que estava no ar sumiu, mesmo sem o celular estar conectado a ela —
    permite vigiar vários roteadores ao mesmo tempo.
- **Alarme**: volume máximo no canal de alarme, vibração, tela cheia sobre a tela de bloqueio, para sozinho em 5 min.
- **Roda em segundo plano** (serviço em primeiro plano) e volta sozinho após reiniciar o celular.
- **Aviso de energia restabelecida** quando a rede volta.
- **Histórico** de eventos.
- **Atualização pelo próprio app** via GitHub Releases.
- Interface em abas (Início, Redes, Ajustes, Histórico), adaptada a celulares, tablets e modo paisagem.

## Instalação

1. Baixe o APK da [página de versões](https://github.com/Allysonubius/monitor-energia/releases/latest) pelo celular.
2. Abra o arquivo e permita "instalar apps desconhecidos" para o navegador, se for pedido.
3. No app, aba **Ajustes**, resolva todos os itens de *Permissões e ajustes do celular*
   (localização, notificações, tela cheia, bateria sem restrições, instalar atualizações).
4. Aba **Redes**: conecte-se a cada Wi-Fi da casa e toque em **Validar**.
5. Aba **Início**: **Testar alarme** e depois **Ativar alarme**.

> Em Xiaomi, Samsung, Motorola etc., coloque também o app como "Sem restrições" / "Início automático"
> nas configurações de bateria do sistema.

## Limitações

- A queda de energia é deduzida pela queda do Wi-Fi: roteador em nobreak ou travado muda o resultado.
- O celular precisa ter bateria (o carregador também desliga na queda).
- Se sair de casa com o alarme ativado, ele vai tocar.

## Compilar

Requisitos: JDK 17+ e Android SDK (platform 35).

```bash
./gradlew assembleRelease   # Windows: gradlew.bat assembleRelease
```

A assinatura usa um arquivo `keystore.properties` (fora do Git):

```properties
storeFile=../keystore/release.jks
storePassword=...
keyAlias=monitor
keyPassword=...
```

Sem esse arquivo o build release sai sem assinatura. As atualizações pelo app só funcionam se
todas as versões forem assinadas com a **mesma chave**.

## Publicar uma nova versão

1. Aumente `versionCode` e `versionName` em `app/build.gradle`.
2. `gradlew assembleRelease`
3. `gh release create vX.Y.Z app/build/outputs/apk/release/MonitorEnergia-vX.Y.Z.apk --notes "..."`

O app compara a tag (`vX.Y.Z`) com a versão instalada e oferece a atualização.
