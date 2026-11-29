# VR Zen (Android)

Player de vídeo em VR para celular Android + óculos tipo Cardboard, escrito em Kotlin.
A análise que originou o projeto está em [docs/ANALISE.md](docs/ANALISE.md).

## O que a versão 0.1 faz

- **Tela inicial**: mostra a logo e pede a permissão de acesso aos arquivos.
- **Galeria local**: pastas do aparelho e, dentro de cada uma, vídeos e imagens em miniaturas,
  em 2 colunas.
- **Outras fontes**: URL http(s) (MP4/MKV/WebM progressivo, HLS e DASH), compartilhamentos
  **SMB 2/3** e servidores **DLNA/UPnP**. Também aparece em "Abrir com" para vídeos e imagens.
- **Imagens**: fotos e panoramas abrem no mesmo visualizador VR (tela, 180° ou 360°, mono/SBS/OU).
- **Projeções**: tela plana, 180° e 360° (equirretangular).
- **3D**: mono, lado a lado (SBS) e sobre/sob (OU), com troca de olhos.
  O formato é deduzido do nome do arquivo (`_180_sbs`, `360_TB`, `3DH`…) e a escolha feita no
  menu fica gravada por vídeo.
- **Modo VR**: tela dividida, rastreio de cabeça pelo giroscópio, correção de lente em 4 níveis e
  ajuste de separação das imagens. **Modo 2D**: tela cheia, arrastar para olhar em volta.
- **Menu dentro do VR**: toque na tela (ou o botão do Cardboard) abre o painel à frente do olhar;
  olhar para um botão por 1,2 s o aciona. Reproduzir/pausar, ±10 s/±30 s, barra de progresso,
  projeção, 3D, olhos, zoom, centralizar, separação, lente, modo e sair.
- **Controle/teclado Bluetooth**: OK/A = selecionar, ◄ ► = ±10 s, ▲ ▼ = zoom, play/pause, Y = centralizar.
- Retoma o vídeo de onde parou.

## Compilar

Requer JDK 17+ e o Android SDK (plataforma 35, build-tools 35).

```sh
echo "sdk.dir=/caminho/do/android-sdk" > local.properties
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # testes de formato, geometria, menu, pastas e DLNA
```

Instalar no celular com a depuração USB ligada: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

## Organização

| Arquivo | Papel |
|---|---|
| `MainActivity.kt` | Tela inicial, galeria por pastas e abas URL e Rede |
| `library/` | Consulta à biblioteca de mídia, miniaturas e bloco quadrado da galeria |
| `VrPlayerActivity.kt` | Player: ExoPlayer, imagens, entrada (toque/teclas), estado do menu |
| `VideoFormat.kt` | Projeção, layout 3D e detecção pelo nome |
| `vr/VrRenderer.kt` | OpenGL ES 2: vídeo por olho, menu, mira e correção de lente |
| `vr/Meshes.kt`, `vr/Mat4.kt` | Esfera/domo/tela e matemática de matrizes |
| `vr/HeadTracker.kt` | Sensor de rotação → matriz de visão |
| `vr/ControlPanel.kt` | Desenho e teste de acerto do menu |
| `net/Smb.kt`, `net/Dlna.kt` | Navegação e leitura em rede |
