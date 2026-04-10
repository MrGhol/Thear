package com.example.androidprojetfac;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {

    EditText input;
    Button runBtn;
    TextView resultText;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        input = findViewById(R.id.input);
        runBtn = findViewById(R.id.runBtn);
        resultText = findViewById(R.id.resultText);

        runBtn.setOnClickListener(v -> handleCommand());
    }

    private void handleCommand() {
        String cmd = input.getText().toString().toLowerCase().trim();

        resultText.setText("You typed: " + cmd);

        if (cmd.startsWith("call")) {
            String number = cmd.replace("call ", "");

            Intent intent = new Intent(Intent.ACTION_DIAL);
            intent.setData(Uri.parse("tel:" + number));
            startActivity(intent);
        }

        else if (cmd.startsWith("map")) {
            String location = cmd.replace("map ", "");

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setData(Uri.parse("geo:0,0?q=" + location));
            startActivity(intent);
        }

        else if (cmd.startsWith("share")) {
            String text = cmd.replace("share ", "");

            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(intent, "Share via"));
        }

        else {
            Toast.makeText(this, "Unknown command", Toast.LENGTH_SHORT).show();
        }
    }
}