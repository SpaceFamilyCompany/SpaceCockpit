package dev.navi.dash;

/**
 * 重ねた画面を、隠す・小さなボタンだけ・全部出す、のどれにするかを決める。
 * CarPlay が地図の全画面かどうかは分からないので、変わったかもしれないときは必ず小さくする。
 * 全部出すのは、小さなボタンか、アプリ一覧のアイコンを押したときだけ（所長の希望）。
 * アイコンを押した直後だけは、CarPlay が開いた知らせが来ても、開いたままにする。
 * カメラは、押したら「地図へ」を押すまで映したままにする（所長の希望）。
 * 単体版（CarPlay を使わない全画面）では、土台の画面が見えている間だけ全部出す。
 * 通話中は隠して終わると戻し、ZLink を離れたときと切断したときは消す。
 */
class PanelState {
    enum Mode { HIDDEN, SMALL, FULL }

    private boolean calling, pageHidden, disconnected, expanded, camera, opening;
    private boolean solo, soloVisible;

    Mode mode() {
        if (solo) return soloVisible ? Mode.FULL : Mode.HIDDEN;
        if (calling || pageHidden || disconnected) return Mode.HIDDEN;
        return expanded ? Mode.FULL : Mode.SMALL;
    }

    /** 隠れたままにならないようにして、小さいボタンから始める。 */
    void start() {
        calling = pageHidden = disconnected = expanded = camera = opening = false;
        solo = soloVisible = false;
    }

    /** 単体版を開いたとき。カメラも出す。 */
    void startSolo(boolean visible) {
        start();
        solo = camera = true;
        soloVisible = visible;
    }

    boolean solo() { return solo; }

    void soloVisible(boolean visible) { soloVisible = solo && visible; }

    /** アイコンを押したとき。左の画面も開く。しばらくしたら、必ず endOpening() を呼ぶ。 */
    void startOpen() {
        start();
        expanded = opening = true;
    }

    void endOpening() { opening = false; }

    void open() {
        if (mode() == Mode.SMALL) expanded = true;
    }

    /** 左の画面をしまう。カメラはそのまま。 */
    void shrink() { expanded = opening = false; }

    boolean camera() { return camera && mode() != Mode.HIDDEN; }

    /** 地図とカメラの切り替え。ボタンを押したときだけ呼ぶ。 */
    void toggleCamera() {
        if (mode() != Mode.HIDDEN) camera = !camera;
    }

    /** 重ねた画面の外（CarPlay など）に触れたとき。カメラは映したままにする。 */
    void outside() { expanded = opening = false; }

    /** ZLink の知らせ。関係のないものなら false。誰でも送れるので、広げるためには使わない。 */
    boolean status(String status) {
        // 単体版は、CarPlay の状態に左右されない。
        if (solo) return false;
        switch (status) {
            case "PHONE_CALL_ON": calling = true; break;
            case "PHONE_CALL_OFF": calling = false; break;
            case "MAIN_PAGE_HIDDEN": pageHidden = true; break;
            case "MAIN_PAGE_SHOW": pageHidden = false; break;
            case "DISCONNECT": disconnected = true; break;
            case "CONNECTED": disconnected = false; break;
            default: return false;
        }
        // 通話の知らせが来たら、その後は自動で開かない。
        if (status.startsWith("PHONE_CALL_")) opening = false;
        expanded = opening;
        if (!status.startsWith("PHONE_CALL_")) camera = false;
        return true;
    }

    @Override public String toString() {
        return "mode=" + mode() + " solo=" + solo + " calling=" + calling + " pageHidden=" + pageHidden
                + " disconnected=" + disconnected;
    }
}
