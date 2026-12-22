package test.apkfixture;

public class Home extends android.app.Activity {
    @Override protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        android.widget.TextView text = new android.widget.TextView(this);
        text.setText(getPackageName());
        setContentView(text);
    }
}
