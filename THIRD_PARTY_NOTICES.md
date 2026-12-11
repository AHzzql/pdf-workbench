# Third-party notices

The Apache-2.0 license in this repository applies to Paperwork's own code. Dependencies, runtimes, fonts, and container packages retain their respective licenses.

| Component | Notice or source |
| --- | --- |
| Spring Boot and Apache PDFBox | [Spring Boot license](https://github.com/spring-projects/spring-boot/blob/main/LICENSE.txt) · [Apache PDFBox](https://pdfbox.apache.org/) |
| Stirling Office Convert | [MIT license, v0.5.0](https://github.com/Stirling-Tools/Stirling-Office-Convert/blob/v0.5.0/LICENSE) |
| Vue, React, and PDF.js | [Vue license](https://github.com/vuejs/core/blob/main/LICENSE) · [React license](https://github.com/facebook/react/blob/main/LICENSE) · [PDF.js license](https://github.com/mozilla/pdf.js/blob/master/LICENSE) |
| Electron and Chromium | Windows packages retain `LICENSE.electron.txt` and `LICENSES.chromium.html` from the Electron distribution. |
| Noto Sans SC | The bundled font's [OFL license](backend/src/main/resources/fonts/OFL.txt) is kept alongside it. PRESS font packages retain their upstream notices through Fontsource. |
| LibreOffice and packages installed in the Docker image | [LibreOffice licensing](https://www.libreoffice.org/about-us/licenses/) and the notices in the distribution packages. |

Dependency versions are listed in the Maven manifest and npm lockfiles. The document workspace layout takes inspiration from [Stirling-PDF](https://github.com/Stirling-Tools/Stirling-PDF), whose [license](https://github.com/Stirling-Tools/Stirling-PDF/blob/main/LICENSE) specifies terms by directory. Paperwork is not affiliated with Stirling-PDF.
