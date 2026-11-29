# Análise: novo player de vídeo VR para Android

Referência: **VaR's VR Video Player** (o aplicativo usado hoje).
Alvo: celular Android + óculos tipo Cardboard.

> A lista de recursos do VaR's abaixo vem de descrições públicas do aplicativo e do que é
> conhecido dele; não foi possível inspecionar a instalação no aparelho. Vale conferir a
> coluna "VaR's" com o uso real e apontar o que estiver faltando ou sobrando.

## 1. Recursos do aplicativo atual e o que entra na primeira versão

| Recurso | VaR's | v0.1 | Observação |
|---|---|---|---|
| Vídeo comum em tela virtual | sim | **sim** | Tela a 3 m, tamanho pelo zoom |
| 180° e 360° (equirretangular) | sim | **sim** | |
| 3D lado a lado e sobre/sob | sim | **sim** | Meio quadro e quadro inteiro |
| Trocar olhos | sim | **sim** | Gravado por vídeo |
| Detecção automática do formato | sim | **sim** | Pelo nome do arquivo |
| Rastreio de cabeça | sim | **sim** | Sensor de rotação; arrastar na tela como reserva |
| Centralizar a vista | sim | **sim** | |
| Controles dentro do VR (olhar) | sim | **sim** | Painel + mira com temporizador |
| Correção de lente | sim | **parcial** | 4 níveis fixos; sem perfil por modelo de óculos |
| Distância entre olhos / separação | sim | **sim** | Deslocamento das imagens |
| Zoom / campo de visão | sim | **sim** | |
| Arquivos locais | sim | **sim** | Galeria por pastas, miniaturas em 2 colunas |
| Reprodução por rede (HTTP) | sim | **sim** | Progressivo, HLS, DASH |
| Rede local | sim | **sim** | SMB 2/3 e DLNA |
| Controle Bluetooth | sim | **parcial** | Teclas fixas, sem remapeamento |
| Retomar de onde parou | sim | **sim** | |
| Modo sem óculos (2D) | sim | **sim** | |
| Legendas | sim | não | Próxima etapa |
| Seleção de faixa de áudio | sim | não | Próxima etapa |
| Olho de peixe, cilíndrico, cubemap | sim | não | Próxima etapa |
| Brilho/contraste/cor | sim | não | Próxima etapa |
| Navegador de arquivos dentro do VR | sim | não | Hoje a escolha é fora do VR |
| Perfis de óculos (QR do Cardboard) | sim | não | Próxima etapa |
| Fotos e panoramas | sim | **sim** | Mesmas projeções e layouts 3D dos vídeos |

## 2. Decisões técnicas

- **Kotlin + OpenGL ES 2.0 próprio**, sem SDK de VR. O Cardboard SDK exige NDK e traz pouco além
  de perfis de lente; um renderizador próprio de ~400 linhas cobre o necessário e roda em
  qualquer aparelho com Android 7+.
- **Media3/ExoPlayer** para decodificação: acelerado por hardware, HLS/DASH prontos e fontes de
  dados extensíveis (usado para o SMB).
- **Vídeo → `SurfaceTexture` → malha**: esfera para 360°, meia esfera para 180°, retângulo para tela
  plana. Cada olho recorta a sua metade do quadro por coordenadas de textura.
- **Correção de lente por pós-processamento**: os dois olhos são desenhados num buffer e
  redesenhados com distorção em barril. Um único caminho de código para vídeo, menu e mira.
- **Menu como textura**: o painel é pintado com `Canvas` num bitmap e mostrado como um plano no
  espaço 3D; o teste de acerto é um raio contra esse plano, igual para olhar e para toque.
- **SMB com jcifs-ng** e **DLNA implementado à mão** (SSDP + SOAP), sem dependência extra.

## 3. Riscos e limites conhecidos

1. **Ainda não foi executado num aparelho.** O ambiente de desenvolvimento não tem emulador com
   aceleração. O projeto compila, o lint não acusa erros e os testes unitários (formato,
   geometria, menu, pastas, DLNA) passam, mas a imagem na tela, o sentido do giroscópio e a reprodução
   real precisam ser validados no celular.
2. **Resolução**: vídeos 180°/360° acima de 4K dependem do decodificador do aparelho.
3. **Codecs**: só o que o Android decodifica nativamente (H.264, HEVC, VP9, AV1 conforme o chip).
   AC3/DTS e contêineres exóticos podem ficar sem áudio.
4. **Senhas SMB** ficam no armazenamento privado do app, sem criptografia adicional.
5. **Tráfego sem TLS** está liberado, pois DLNA e servidores caseiros usam http.
6. **Sem giroscópio** o modo VR só responde ao arrastar na tela.

## 4. Próximas etapas sugeridas

1. Testar no aparelho e ajustar: sentido dos eixos, níveis de lente, tamanho do menu.
2. Legendas (SRT/embutidas) e escolha de faixa de áudio.
3. Navegador de arquivos dentro do VR.
4. Projeções olho de peixe e cubemap; perfis de óculos.
5. Ajustes de imagem (brilho, contraste, saturação) no shader.
