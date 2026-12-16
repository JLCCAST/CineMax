package com.cinemax.notificaciones.correo;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class CodigoQrTest {

    @Test
    void el_png_se_lee_como_el_codigo_de_la_compra() throws Exception {
        byte[] png = CodigoQr.png("TXN-1A2B3C4D5E6F", 300);

        BufferedImage imagen = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(imagen.getWidth()).isEqualTo(300);
        String leido = new QRCodeReader()
                .decode(new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(imagen))))
                .getText();
        assertThat(leido).isEqualTo("TXN-1A2B3C4D5E6F");
    }
}
