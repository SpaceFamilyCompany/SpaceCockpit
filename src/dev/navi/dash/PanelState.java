package dev.navi.dash;

/**
 * 重ねた画面を、隠す・小さなボタンだけ・全部出す、のどれにするかを決める。
 * CarPlay が地図の全画面かどうかは分からないので、変わったかもしれないときは必ず小さくする。
 * 全部出すのは、小さなボタンを押したときだけ。自動では広げない。
 * カメラは、押したら「地図へ」を押すまで映したままにする（所長の希望）。
 * 通話中は隠して終わると戻し、ZLink を離れたときと切断したときは消す。
 */
class PanelState {
    enum Mode { HIDDEN, SMALL, FULL }

    private boolean calling, pageHidden, disconnected, expanded, camera;

    Mode mode() {
        if (calling || pageHidden || disconnected) return Mode.HIDDEN;
        return expanded ? Mode.FULL : Mode.SMALL;
    }

    /** アイコンから開いたとき。隠れたままにならないようにするが、小さいボタンから始める。 */
    void start() {
        calling = pageHidden = disconnected = expanded = camera = false;
    }

    void open() {
        if (mode() == Mode.SMALL) expanded = true;
    }

    /** 左の画面をしまう。カメラはそのまま。 */
    void shrink() { expanded = false; }

    boolean camera() { return camera && mode() != Mode.HIDDEN; }

    /** 地図とカメラの切り替え。ボタンを押したときだけ呼ぶ。 */
    void toggleCamera() {
        if (mode() != Mode.HIDDEN) camera = !camera;
    }

    /** 重ねた画面の外（CarPlay など）に触れたとき。カメラは映したままにする。 */
    void outside() { expanded = false; }

    /** ZLink の知らせ。関係のないものなら false。誰でも送れるので、広げるためには使わない。 */
    boolean status(String status) {
        switch (status) {
            case "PHONE_CALL_ON": calling = true; break;
            case "PHONE_CALL_OFF": calling = false; break;
            case "MAIN_PAGE_HIDDEN": pageHidden = true; break;
            case "MAIN_PAGE_SHOW": pageHidden = false; break;
            case "DISCONNECT": disconnected = true; break;
            case "CONNECTED": disconnected = false; break;
            default: return false;
        }
        expanded = false;
        if (!status.startsWith("PHONE_CALL_")) camera = false;
        return true;
    }

    @Override public String toString() {
        return "mode=" + mode() + " calling=" + calling + " pageHidden=" + pageHidden
                + " disconnected=" + disconnected;
    }
}
